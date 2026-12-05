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

- [x] T301 (b3ee42e) `docs/demo.http` (upload responde `RECEIVED`; parte
  8: Kafka parado e reprocesso), README (reprocesso, Kafka fora não dá
  `503`), arquitetura (§2 com o outbox, §6 sem o dual write).
- [x] T302 (ab53678) **D1 e D2:** Kafka parado no upload; documento `FAILED` pela
  chave errada, reprocessado com a certa.
  *Rodada pelo Claude em 05/12/2026 ~12h55–13h03 (Gemini de verdade,
  recorte 702), esperando a confirmação do Andrews.* A V4 e a V5 rodaram
  no banco do compose (nenhum `RECEIVED` antigo lá). **D1:** `docker
  compose stop kafka`; upload do recorte pela ana → `202` em 0,97 s,
  `RECEIVED`. Log: `INFO` "Falha ao publicar no Kafka; os eventos esperam
  no outbox (TimeoutException: Topic document-uploaded not present in
  metadata after 5000 ms.)", tentativas a cada ~7 s (5 s do
  `max.block.ms` + 2 s), e o `WARN` "Kafka indisponível: 1 eventos
  pendentes, o mais antigo há 1 min 1 s". Kafka de volta às 12:56:30 →
  às 12:56:39 "Evento publicado; documento na fila (esperou 1 min 29 s no
  outbox)", "Publicação no Kafka retomada", 18 trechos e `INDEXED` em 3 s;
  a linha do outbox com `attempts` 12. **Achado:** o `LoggingProducerListener`
  do Boot soltava um `ERROR` com o evento inteiro a cada tentativa (12 no
  log). Corrigido no `5568238` (listener que não loga; mensagens sem o "1
  eventos"); conferido de novo com o Kafka parado ~30 s e o `sample.pdf`:
  nenhum `ERROR`, só o `INFO` da falha e o da volta ("pendentes no outbox:
  0"), `INDEXED`. **D2:** aplicação com `--ai.gemini.api-key=chave-invalida`;
  upload pela bia (grupo `todos`) → `FAILED`, "Chave da API do Gemini
  inválida; confira a GEMINI_API_KEY". Subida com a chave certa: ana
  (lê pelo `todos`) → `403` "Só quem enviou o documento pode
  reprocessá-lo"; edu (só `financeiro`) → `404`; bia → `202` `RECEIVED`,
  log "Reprocesso pedido; documento de volta pra fila (o erro era: Chave
  da API do Gemini inválida...)", `INDEXED` em 5 s com `errorMessage`
  nulo, sem reenviar o arquivo; bia de novo → `409` "O documento está
  INDEXED; só documento FAILED é reprocessado". Outbox com dois eventos
  do documento (upload e reprocesso), cada um publicado em 1–2 s. Cota
  gasta: ~37 (18 + 18 + 1).
  **Confirmado pelo Andrews em 05/12/2026: "confirmo a D1 e a D2".**
- [ ] T303 Revisão de coerência (spec, plan, tasks, roadmap, arquitetura,
  `docs/sdd.md`, README, CHANGELOG), `VERSION` 0.6.0, spec `congelada`
  com `implementacao: "0.6.0"`. Tag `v0.6.0`.
