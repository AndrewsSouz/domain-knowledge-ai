# domain-knowledge-ai

[![CI](https://github.com/AndrewsSouz/domain-knowledge-ai/actions/workflows/ci.yml/badge.svg)](https://github.com/AndrewsSouz/domain-knowledge-ai/actions/workflows/ci.yml)
[![Dependency-Check](https://github.com/AndrewsSouz/domain-knowledge-ai/actions/workflows/dependency-check.yml/badge.svg)](https://github.com/AndrewsSouz/domain-knowledge-ai/actions/workflows/dependency-check.yml)
[![Quality Gate](https://sonarcloud.io/api/project_badges/measure?project=AndrewsSouz_domain-knowledge-ai&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=AndrewsSouz_domain-knowledge-ai)
[![Cobertura](https://sonarcloud.io/api/project_badges/measure?project=AndrewsSouz_domain-knowledge-ai&metric=coverage)](https://sonarcloud.io/summary/new_code?id=AndrewsSouz_domain-knowledge-ai)

RAG corporativo em Java e Spring Boot: os documentos da empresa sobem pela
API, são indexados de forma assíncrona, e a pergunta em linguagem natural
volta respondida **com as fontes**, só a partir do que a pessoa tem
permissão pra ler.

```http
POST /v1/questions
X-User-Id: demo
X-User-Groups: todos

{ "question": "como funciona trample?" }
```

```json
{
  "answered": true,
  "answer": "Trample permite que, ao atacar, o controlador da criatura primeiro atribua dano letal às criaturas que a bloqueiam. [...] qualquer dano excedente pode ser distribuído [...] ao jogador (ou planeswalker) que está sendo atacado. [1][2]",
  "sources": [
    { "number": 1, "documentTitle": "Comprehensive Rules", "pageStart": 152, "score": 0.76, "content": "[...] 702.19b The controller of an attacking creature with trample first assigns damage [...]" }
  ]
}
```

Sem trecho relevante, a resposta é "não encontrei", sem chamar o LLM. O
corpus da demo são as regras oficiais de Magic: The Gathering, um documento
público, longo e numerado, o que deixa conferir cada fonte.

## Arquitetura

```mermaid
flowchart LR
    client([Cliente]) -->|POST /v1/documents| api[API Spring Boot]
    api -->|original| s3[(Storage S3)]
    api -->|documento + evento, uma transação| pg[(PostgreSQL)]
    pg -->|outbox| kafka{{Kafka}}
    kafka --> worker[Indexação]
    worker -->|trechos + embeddings| pgv[(pgvector)]
    client -->|POST /v1/questions| api
    api -->|busca, só no que a pessoa lê| pgv
    api -->|prompt com os trechos| llm[(LLM)]
    api -->|histórico| mongo[(MongoDB)]
```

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
