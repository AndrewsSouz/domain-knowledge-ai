# domain-knowledge-ai

[![CI](https://github.com/AndrewsSouz/domain-knowledge-ai/actions/workflows/ci.yml/badge.svg)](https://github.com/AndrewsSouz/domain-knowledge-ai/actions/workflows/ci.yml)
[![Dependency-Check](https://github.com/AndrewsSouz/domain-knowledge-ai/actions/workflows/dependency-check.yml/badge.svg)](https://github.com/AndrewsSouz/domain-knowledge-ai/actions/workflows/dependency-check.yml)
[![Quality Gate](https://sonarcloud.io/api/project_badges/measure?project=AndrewsSouz_domain-knowledge-ai&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=AndrewsSouz_domain-knowledge-ai)
[![Cobertura](https://sonarcloud.io/api/project_badges/measure?project=AndrewsSouz_domain-knowledge-ai&metric=coverage)](https://sonarcloud.io/summary/new_code?id=AndrewsSouz_domain-knowledge-ai)

RAG corporativo em Java e Spring Boot: os documentos da empresa sobem pela
API, são indexados de forma assíncrona, e a pergunta em linguagem natural
volta respondida **com as fontes**, só a partir do que a pessoa tem
permissão pra ler.

![A pergunta "o que faz lifelink?" feita à API no terminal: a resposta cita as fontes [1] e [4], e a lista de fontes traz as páginas 150 e 37 das Comprehensive Rules.](docs/imagens/pergunta.png)

A resposta cita as fontes pelo número, e cada fonte aponta a página das
regras de onde o trecho saiu. O corpus da demo são as regras oficiais de
Magic: The Gathering, um documento público, longo e numerado, o que deixa
conferir cada fonte.

<details>
<summary>Mais telas: a recusa, o trace no Jaeger e o painel no Grafana</summary>

**Sem trecho relevante, a resposta é "não encontrei"**, sem chamar o LLM.

![A pergunta "qual a capital da França?" feita à API no terminal volta com "Não encontrei essa informação nos documentos." e a lista de fontes vazia.](docs/imagens/recusa.png)

**Um trace do upload ao `INDEXED`**: a requisição, a publicação pelo
outbox, o Kafka e as etapas da indexação (extração, embeddings e gravação
dos trechos).

![Trace no Jaeger com 8 spans: http post /v1/documents, outbox publish, document-uploaded send, document-uploaded process, index document, extract text, embedding batch e write chunks, num total de 7,5 s.](docs/imagens/jaeger-trace.png)

**O painel no Grafana**, no perfil de observabilidade do compose:
perguntas por minuto, duração de cada etapa, tokens e recusas do provedor.

![Painel do Grafana com as seções Perguntas e Provedor do LLM: perguntas por minuto respondidas e abaixo do limiar, duração p95 do embedding, da busca e do LLM, tokens por minuto e recusas do provedor, nenhuma no período.](docs/imagens/grafana.png)

</details>

## Arquitetura

```mermaid
flowchart LR
    client([Cliente])

    subgraph api["API · síncrona"]
        upload["Upload"]
        ask["Pergunta"]
    end

    subgraph async["Indexação · assíncrona"]
        pub["Publicador<br/>do outbox"]
        kafka{{"Kafka"}}
        indexer["Extrai, quebra<br/>em trechos e gera<br/>os embeddings"]
    end

    s3[("Storage S3<br/>original")]
    pgdoc[("PostgreSQL<br/>documento + outbox")]
    pgv[("PostgreSQL · pgvector<br/>trechos + vetores")]
    mongo[("MongoDB<br/>histórico")]
    emb["Embedding<br/>Gemini"]
    llm["LLM<br/>Gemini ou Groq"]

    client -->|"POST /v1/documents"| upload
    upload -->|original| s3
    upload -->|"documento + evento,<br/>uma transação"| pgdoc
    pgdoc -->|"pendentes,<br/>a cada 2 s"| pub
    pub --> kafka
    kafka --> indexer
    indexer --> emb
    indexer -->|"trechos + vetores"| pgv

    client -->|"POST /v1/questions"| ask
    ask -->|histórico| mongo
    ask -->|"prompt com os trechos"| llm
    ask -->|"top-k só no que<br/>a pessoa pode ler"| pgv

    classDef service fill:#dbeafe,stroke:#2563eb,color:#0b1f44
    classDef store fill:#dcfce7,stroke:#16a34a,color:#052e16
    classDef provider fill:#f3e8ff,stroke:#9333ea,color:#3b0764,stroke-dasharray:4 3
    classDef actor fill:#f1f5f9,stroke:#64748b,color:#0f172a

    class upload,ask,pub,indexer service
    class kafka,s3,pgdoc,pgv,mongo store
    class emb,llm provider
    class client actor

    style api fill:transparent,stroke:#2563eb,stroke-dasharray:6 4
    style async fill:transparent,stroke:#2563eb,stroke-dasharray:6 4

    linkStyle 0,1,2,3,4,5,6,7 stroke:#3b82f6,stroke-width:2px
    linkStyle 8,9,10,11 stroke:#f59e0b,stroke-width:2px
```

Em azul, o caminho do documento; em laranja, o da pergunta. Em verde, o
que guarda dados; em lilás, os provedores de IA. Os dois PostgreSQL são o
mesmo servidor, desenhados separados pelos dois papéis.

Um monólito modular: os domínios (ingestão, indexação, recuperação,
resposta, conversa) são pacotes com fronteiras conferidas no build pelo
ArchUnit, e o Kafka separa o lado síncrono do assíncrono no mesmo processo.

## Destaques

- **O upload não depende do Kafka.** Documento e evento gravam na mesma
  transação (outbox); com o Kafka fora, a API responde `202` e o evento sai
  quando ele volta. ([ADR 0013](docs/adr/0013-outbox-com-polling.md))
- **Permissão antes do top-k.** O filtro de quem pode ler fica na consulta
  vetorial, antes dos 5 trechos mais parecidos e do LLM: trecho proibido
  nunca chega ao prompt. ([ADR 0011](docs/adr/0011-identidade-pelo-gateway.md))
- **Conversa que entende a continuação.** "E se ela também tiver first
  strike?" é reescrita com o histórico antes da busca.
  ([spec 005](specs/005-conversa/spec.md))
- **Um trace do upload ao `INDEXED`.** O contexto do trace viaja com o
  evento pelo outbox; métricas e painel num perfil opcional do compose.
  ([ADR 0014](docs/adr/0014-trace-pelo-outbox.md))
- **Qualidade medida, não suposta.** 28 perguntas feitas à aplicação: nas
  que as regras respondem, a regra certa vem entre os 5 trechos da busca em
  95%; nas que não, nenhuma resposta inventada.
  ([avaliação](docs/avaliacao.md))
- **Build sem chave nem custo.** Os provedores de IA são fake por padrão e
  trocáveis por configuração (Gemini ou Groq); CI com Dependency-Check e
  SonarCloud. ([ADR 0006](docs/adr/0006-fake-first.md))

## Rodar

Com JDK 25 e Docker:

```bash
docker compose up -d     # PostgreSQL, Kafka, storage S3 e MongoDB
./gradlew bootRun        # http://localhost:8080
```

A API fica no [Swagger UI](http://localhost:8080/swagger-ui.html). Sem
chaves, a aplicação sobe com o embedding e o LLM fake; pra respostas de
verdade, as chaves no `.env` estão em
[docs/configuracao.md](docs/configuracao.md), junto com a demo, o perfil de
observabilidade e os testes.

**Stack:** Java 25, Spring Boot 4.1, Spring AI 2.0, Kafka 4, PostgreSQL 18
com pgvector, MongoDB 8, storage S3, Gemini e Groq, Micrometer e
OpenTelemetry, Testcontainers e ArchUnit.

## Documentação

- [Como rodar e configurar](docs/configuracao.md): provedores, API, demo,
  observabilidade, testes e avaliação
- [Arquitetura](docs/arquitetura.md) e [decisões (ADRs)](docs/adr/)
- [Avaliação das respostas](docs/avaliacao.md)
- [Roadmap](docs/roadmap.md), com as limitações conhecidas e o backlog
- [Como o projeto é organizado](docs/sdd.md): spec, plano e tarefas de
  cada entrega em [specs/](specs/); mudanças no [CHANGELOG](CHANGELOG.md)

## Licença

[MIT](LICENSE). As Comprehensive Rules usadas na demo são da Wizards of the
Coast, não fazem parte do repositório e não estão cobertas por esta licença.
