# Tasks — Fatia 6, resiliência da indexação (spec 006)

`[ ]` pendente, `[~]` em andamento, `[x]` concluída (com o hash do commit),
`[-]` cancelada. Task com critério A fecha quando o teste passa no
`./gradlew build`; task com critério D fecha quando o roteiro manual é
executado e confirmado.

## T0 — Outbox

Fim do bloco: um evento gravado no outbox chega ao Kafka, e os publicados
antigos somem. O upload ainda publica direto.

- [x] T001 (4dae3b1) `V4__create_outbox_event.sql`; `OutboxEvent`,
  `OutboxRepository` (insert, pendentes com `for update skip locked`,
  marcar publicado, registrar falha, contar pendentes), `Outbox.append`
  (serializa com o `JsonMapper`, `Propagation.MANDATORY`),
  `OutboxProperties`. Testes do repositório.
- [x] T002 (64fc62e) `OutboxPublisher` (`@Scheduled`, `StringSerializer` no
  producer do Boot, um por vez esperando o ack, parada no primeiro erro,
  `attempts` e `last_error`, `OutboxEventPublished`, `WARN` do pendente
  antigo e `INFO` da volta), `OutboxConfiguration` com o
  `@EnableScheduling`, desligamento do agendador. A5; ordem e parada do
  lote.
- [x] T003 (01512f8) `OutboxCleaner`. A8.

## T1 — Upload pelo outbox

Fim do bloco: o upload não chama o Kafka, e o Kafka fora não dá mais `503`.

- [x] T101 (cb1867d) `DocumentEnqueuer` (`registerAndEnqueue`, `requeue`); upload e
  reenvio pelo outbox (só `FAILED` volta pra fila; `resetForRetry` vira
  `resetFailed`; V5 com o evento dos `RECEIVED` antigos, spec 0.6.2);
  `DocumentQueuedListener` (`RECEIVED → QUEUED`, log
  com `[documentId]`); saem o `IngestionProducer`, o
  `EventPublishException` e o `503`; regra do `KafkaTemplate` no
  `ArchitectureTest`; `KafkaOutageIntegrationTest` com o comportamento
  novo; comentário do producer no `application.yml`. A1, A2, A3, A4, A9,
  RNF5.

## T2 — Reprocesso

Fim do bloco: o dono reprocessa um documento `FAILED` sem reenviar o
arquivo.

- [x] T201 (0190431) `DocumentReprocessService`, `DocumentReprocessController`,
  `DocumentNotOwnedException` (`403`) e `DocumentNotFailedException`
  (`409`) no `ApiExceptionHandler`. A6, A7.

## T3 — Demo e fechamento

Fim do bloco: D1 e D2 confirmadas, versão 0.6.0.

- [ ] T301 `docs/demo.http` (upload responde `RECEIVED`; parte 8: Kafka
  parado e reprocesso), README (reprocesso, Kafka fora não dá `503`),
  arquitetura (§2 com o outbox, §6 sem o dual write).
- [ ] T302 **D1 e D2:** Kafka parado no upload; documento `FAILED` pela
  chave errada, reprocessado com a certa.
- [ ] T303 Revisão de coerência (spec, plan, tasks, roadmap, arquitetura,
  `docs/sdd.md`, README, CHANGELOG), `VERSION` 0.6.0, spec `congelada`
  com `implementacao: "0.6.0"`. Tag `v0.6.0`.
