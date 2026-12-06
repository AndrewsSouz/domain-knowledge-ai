# Como o projeto é organizado

O projeto segue *Spec-Driven Development*: cada entrega nasce de uma
especificação escrita, e as decisões técnicas ficam registradas perto do
código.

```
visão (docs/visao.md) + arquitetura (docs/arquitetura.md)
  -> spec (o quê e por quê) -> plan (como) -> tasks (ordem) -> código + testes
                                     \-> ADR (decisões técnicas)
                                                           \-> CHANGELOG (o que mudou)
```

| Onde | O que tem |
| --- | --- |
| `docs/visao.md` | Problema, escopo e o que fica de fora. |
| `docs/arquitetura.md` | Componentes, fluxos, ciclo de vida do documento, evento Kafka. |
| `docs/roadmap.md` | Fatias de entrega e backlog. |
| `docs/adr/` | Uma decisão técnica por arquivo: contexto, decisão, alternativas, consequências. |
| `specs/NNN-slug/spec.md` | Escopo de uma fatia: requisitos e critérios de aceite. |
| `specs/NNN-slug/plan.md` | Como a fatia é implementada: pacotes, contratos, schema, tópicos. |
| `specs/NNN-slug/tasks.md` | Checklist ordenado (`[ ]` pendente, `[~]` em andamento, `[x]` concluída com o hash do commit, `[-]` cancelada). |
| `docs/boas-praticas.md` | Como o código é escrito e revisado, e quem ganha quando dois princípios brigam. |
| `CHANGELOG.md` | Mudanças por versão. |

## Critérios de aceite

Cada spec separa dois tipos:

- **A (automático):** vira teste. Unitário pra regra pura; integração com
  Testcontainers (Postgres, Kafka e storage S3 de verdade) pra fluxo.
- **D (demo):** roteiro manual reproduzível (`docs/demo.http` ou `curl`) com o
  `docker compose` de pé.

## Versionamento

- O arquivo `VERSION` é a fonte da versão; o Gradle lê dele.
- Cada fatia entregue é um MINOR (fatia 1 = 0.1.0...). A fatia 7 é entregue
  em blocos, e cada bloco é um MINOR (0.7.0 a 0.9.0); o último fecha a
  `1.0.0` = fatias 1 a 7.
- Schema só muda por migration Flyway nova.

## Pacotes

Pacote base `com.domainknowledge`. No primeiro nível ficam os **domínios**
(`document`, `ingestion`, `indexing`, `retrieval`, `chat`, `conversation`),
organizados por conceito de negócio, e o `shared`, com o que é de todos. O que fala com sistema externo
fica em `infrastructure/<sistema>` (`storage`, `kafka`, `ai`). Dentro de
cada um, um subpacote por papel da classe, criado quando aparece a primeira:

| Subpacote | O que vai | Exemplo |
| --- | --- | --- |
| `model` | entidades, enums e records de dados, inclusive os DTOs da API | `document.model.Document`, `retrieval.model.SearchRequest` |
| `exception` | exceções | `document.exception.DocumentNotFoundException` |
| `repository` | acesso ao banco | `indexing.repository.ChunkRepository` |
| `service` | regras, orquestração e interfaces que o resto da aplicação usa | `document.service.DocumentLifecycle`, `infrastructure.storage.service.ObjectStorage` |
| `integration` | clientes de sistemas externos e os fakes deles | `infrastructure.ai.integration.GeminiEmbeddingIntegration` |
| `messaging` | consumer do Kafka, o publicador do outbox e quem reage à publicação de um evento | `indexing.messaging.IngestionConsumer`, `infrastructure.kafka.messaging.OutboxPublisher` |
| `controller` | endpoints HTTP, só eles | `retrieval.controller.SearchController` |
| `handler` | tradução de erro em resposta HTTP | `shared.handler.ApiExceptionHandler` |
| `security` | identidade de quem chama: leitura dos cabeçalhos do gateway, `401` | `shared.security.GatewayHeaderAuthenticationFilter` |
| `observability` | contexto de log (MDC); métricas e tracing | `shared.observability.LogContext` |
| `advisor` | advisors do `ChatClient` (interceptores do Spring AI) | `infrastructure.ai.advisor.ProviderErrorAdvisor` |
| `translator` | tradução do erro de um provedor pra exceção da aplicação | `infrastructure.ai.translator.GeminiChatErrorTranslator` |
| `converter` | conversão da saída estruturada do LLM (o schema que vai no prompt e a leitura da resposta) | `infrastructure.ai.converter.PortableOutputConverter` |
| `config` | `@Configuration`, propriedades e o que roda na subida | `shared.config.ClockConfiguration` |
| `health` | indicadores do `/actuator/health` | `infrastructure.storage.health.StorageHealthIndicator` |
| `util` | funções puras: classe `final`, construtor privado, só membros estáticos | `shared.util.DurationFormat` |

Nos testes, os pacotes espelham os de produção e só têm testes. Teste de
ponta a ponta de um domínio fica na raiz dele
(`retrieval.SearchApiIntegrationTest`); teste que cruza tudo, na raiz
(`ObservabilityIntegrationTest`). Dublês, fixtures e configuração de teste
ficam em `support/`.

A avaliação das respostas (spec 007) é um programa à parte, no source set
`evaluation` (`src/evaluation`): fala com a aplicação só pela API, não
entra no jar e roda pelo `./gradlew evaluate`. Usa os mesmos papéis, em
`com.domainknowledge.evaluation.<papel>`; os testes dela ficam em
`src/test`, no pacote espelhado.

## Regras do código

As de escrita e revisão (responsabilidade, interfaces, repetição, testes)
estão em [`docs/boas-praticas.md`](boas-praticas.md). As de organização:

- Código em inglês; documentação em português.
- Pacotes: domínios no primeiro nível, sistemas externos em
  `infrastructure/`, e dentro de cada um subpacotes por papel (tabela
  abaixo). O `ArchitectureTest` falha o build se uma classe ficar fora.
- Lombok pra getters; objetos criados por builder, inclusive `record`.
- Um commit por task, com o build verde.
- Storage e embedding ficam atrás de uma interface do projeto
  (`ObjectStorage`, `EmbeddingIntegration`); o LLM, atrás do `ChatClient` do
  Spring AI (ADR 0009). A regra de negócio não importa SDK de fornecedor, e o
  `ArchitectureTest` confere. O Kafka fica atrás de adaptadores
  (`messaging`), sem interface: o `KafkaTemplate` já é a abstração do Spring,
  e não há troca de broker prevista. Nenhum domínio publica direto: o evento
  vai pro outbox, na transação do dado que o gerou, e só o
  `infrastructure.kafka` usa o `KafkaTemplate` (ADR 0013).
- Provedores de IA têm implementação fake determinística; nenhum teste chama
  serviço pago e a aplicação sobe sem chave.
- O Kafka leva referência ao arquivo, nunca o arquivo.
- Sobe com `docker compose up -d` + `./gradlew bootRun`.
- Versões de dependência fixas.
- Nenhum segredo no repositório (`.env` fora do git, `.env.example` dentro).
- O corpus de demonstração é fictício ou público.
