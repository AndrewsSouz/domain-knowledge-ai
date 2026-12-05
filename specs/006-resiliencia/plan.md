# Plano técnico — Fatia 6, resiliência da indexação (spec 006)

Derivado da spec 006 v0.6.2. Aqui fica o "como"; o "por quê" do outbox com
polling está no ADR 0013. Nomes de código em inglês.

## 1. Respostas ao §7 da spec

1. **Tabela:** `outbox_event`, com id sequencial (a ordem de gravação),
   tópico, chave, evento em `jsonb`, datas de criação e publicação,
   tentativas e o último erro. Detalhe no §4.
2. **Polling e lote:** a cada 2 s, até 50 eventos por vez, os dois
   configuráveis. Upload é coisa de gente, não de máquina: 50 a cada 2 s
   sobra. Mais frequente seria consulta ao banco sem ganho: o atraso de
   publicação some perto do tempo da indexação (spec 006 v0.6.1, RNF2).
3. **Falha no meio do lote:** o lote **para** no evento que falhou. Os
   anteriores ficam marcados; o que falhou e os de trás esperam o próximo
   ciclo. Assim nenhum evento passa na frente de outro mais antigo (dois
   eventos do mesmo documento saem na ordem). Com o Kafka fora, é o
   primeiro evento que falha, e o lote inteiro espera.
4. **O que sai da spec 001:** o `IngestionProducer`, o
   `EventPublishException` e o `503` dele saem; o upload responde `202` com
   o documento em `RECEIVED` (antes vinha `QUEUED`), e o `QUEUED` chega
   logo depois, quando o evento é publicado. O A8 da spec 001 vira o A3
   desta (o `KafkaOutageIntegrationTest` continua pausando o container). A
   parte 2 do `docs/demo.http` continua valendo (é o consumidor desligado,
   não o Kafka); o upload 13 passa a esperar `RECEIVED` e o 14, `QUEUED`.
5. **Agendamento:** `@Scheduled` com intervalo fixo depois do fim do ciclo
   anterior (`fixedDelay`), com `@EnableScheduling`. No desligamento, o
   Spring espera o ciclo em andamento por até 10 s
   (`spring.task.scheduling.shutdown`); se a aplicação morrer no meio, a
   transação do lote não confirma e os eventos voltam a ser pendentes
   (spec 006, RF3).

## 2. Versões e dependências novas

Nenhuma. Postgres, Spring Kafka, `JdbcClient` e o agendamento do Spring já
estão no projeto.

## 3. Pacotes e classes

O outbox é genérico (tópico, chave e JSON) e fica em
`infrastructure/kafka`, que não conhece os domínios (regra do
`ArchitectureTest`). O domínio grava o evento pelo `Outbox` e fica sabendo
da publicação por um evento do Spring.

```
infrastructure/kafka/
  model/OutboxEvent                  linha do outbox: id, topic, key, payload (JSON), createdAt
  model/OutboxEventPublished         evento do Spring depois da publicação: topic, key,
                                     createdAt, publishedAt
  repository/OutboxRepository        JdbcClient: insert, pendentes com for update skip locked,
                                     marcar publicado, registrar falha, contar pendentes, limpar
  service/Outbox                     append(topic, key, payload): serializa e grava; exige
                                     transação aberta (Propagation.MANDATORY)
  messaging/OutboxPublisher          @Scheduled: lote de pendentes → Kafka → marcado; WARN
                                     do pendente antigo
  service/OutboxCleaner              @Scheduled: apaga os publicados mais velhos que o prazo
  model/OutboxBacklog                quantos pendentes e o mais antigo (o WARN)
  config/OutboxConfiguration         @EnableScheduling
  config/OutboxProperties            outbox.*
ingestion/
  service/DocumentEnqueuer           @Transactional: registerAndEnqueue (documento + evento),
                                     requeue (FAILED → RECEIVED + evento; reenvio e reprocesso)
  service/DocumentUploadService      usa o DocumentEnqueuer; não chama mais o Kafka
  service/DocumentReprocessService   reprocesso (RF5, RF6): lê, confere o dono, reenfileira
  messaging/DocumentQueuedListener   OutboxEventPublished do tópico document-uploaded →
                                     RECEIVED → QUEUED, log com [documentId]
  controller/DocumentReprocessController   POST /v1/documents/{id}/reprocess
  exception/DocumentNotOwnedException      403
  exception/DocumentNotFailedException     409, com o status atual
  messaging/IngestionProducer        sai
  exception/EventPublishException    sai
document/
  service/DocumentLifecycle          resetForRetry (RECEIVED|FAILED) vira resetFailed (só FAILED)
shared/handler/ApiExceptionHandler   − 503 da publicação; + 403 e 409 do reprocesso
src/main/resources/db/migration/
  V4__create_outbox_event.sql
  V5__outbox_for_received_documents.sql   evento dos RECEIVED de antes do outbox
```

- **Regra nova no `ArchitectureTest`:** `KafkaTemplate` só em
  `infrastructure.kafka`. Nenhum domínio publica direto no Kafka; tudo
  passa pelo outbox. É a regra que impede a volta do dual write.
- **Por que o `DocumentEnqueuer`:** o `DocumentUploadService` grava no
  storage antes (fora de transação, ADR 0004) e trata o duplicado depois
  de uma falha de `unique`, que no Postgres aborta a transação. A
  transação certa é só "documento + evento", numa classe à parte (uma
  chamada de método `@Transactional` dentro da própria classe não passa
  pelo proxy do Spring). O `DuplicateDocumentException` sai da transação
  desfeita, e o upload trata o duplicado fora dela, como hoje.
- **Por que um evento do Spring pro `QUEUED`:** o publicador não pode
  chamar o `DocumentLifecycle` (infraestrutura não conhece domínio). Ele
  publica o `OutboxEventPublished`, e o `DocumentQueuedListener` da
  ingestão marca o documento. O listener roda síncrono, dentro da
  transação do lote: publicado e `QUEUED` confirmam juntos.

## 4. Tabela

```sql
create table outbox_event (
    id           bigint generated always as identity primary key,
    topic        varchar(255) not null,
    message_key  varchar(255) not null,
    payload      jsonb        not null,
    created_at   timestamptz  not null,
    published_at timestamptz,
    attempts     int          not null default 0,
    last_error   text
);

-- Pendentes na ordem; o índice só tem os não publicados.
create index idx_outbox_event_pending on outbox_event (id) where published_at is null;
-- Limpeza dos publicados.
create index idx_outbox_event_published on outbox_event (published_at) where published_at is not null;
```

- **Id sequencial**, não UUID: é ele que dá a ordem de publicação. Dois
  uploads simultâneos podem confirmar fora da ordem dos ids, mas são de
  documentos diferentes, e a ordem só importa por documento (a chave da
  mensagem).
- **`jsonb`:** dá pra consultar o evento pelo `psql` (`payload->>'documentId'`).
  O Postgres normaliza o JSON (ordem das chaves, espaços); o consumidor lê
  pelo nome do campo, então tanto faz.
- O `eventId` continua dentro do evento (rastreio, spec 001).

## 5. Upload e reprocesso

```
DocumentUploadService.upload
  1. grupos, tipo, hash, duplicado por dono                (como hoje)
  2. storage                                               (fora da transação)
  3. DocumentEnqueuer.registerAndEnqueue ─┐ transação
       DocumentLifecycle.register         │  insert document (RECEIVED)
       Outbox.append(document-uploaded)   │  insert outbox_event
                                        ──┘ commit → 202, RECEIVED
     DuplicateDocumentException (corrida) → transação desfeita → trata o duplicado

duplicado em FAILED (spec 006, RF7)
  DocumentEnqueuer.requeue ── transação: resetFailed + Outbox.append
duplicado em RECEIVED, QUEUED, PROCESSING ou INDEXED → 200, sem evento
```

- **Todo `RECEIVED` tem evento no outbox.** O documento nasce `RECEIVED`
  com o evento na mesma transação, e só sai de `RECEIVED` quando o evento é
  publicado. Os que ficaram `RECEIVED` antes do outbox (publicação falhou
  no upload, spec 001, RF8) ganham o evento na V5, montado em SQL com o
  contrato do `DocumentUploadedEvent` (um teste lê esse JSON com o
  deserializador do consumidor).
- **Achado da T101:** o desenho anterior reenfileirava também o
  `RECEIVED`. O mesmo arquivo mandado duas vezes dentro de um ciclo do
  polling recebia `202` e um evento a mais, contra o A3 da spec 001 (`200`
  e nenhum evento novo). Por isso o RF7 da spec 0.6.2 e a V5.

```
DocumentReprocessService.reprocess(id, caller)
  1. DocumentQueryService.getReadable(id, caller)      não lê → 404
  2. uploadedBy == caller.id?                          não (ou sem dono) → 403
  3. DocumentEnqueuer.requeue ── transação
       resetFailed (FAILED → RECEIVED, sem errorMessage)   false → 409 com o status
       Outbox.append(document-uploaded)
  → 202, documento RECEIVED
```

- O `resetFailed` só aceita `FAILED`. Dois pedidos de reprocesso ao mesmo
  tempo (ou um reprocesso e um reenvio): o `UPDATE` condicional deixa um
  passar; o outro recebe `409`.

## 6. Publicador

Um ciclo, a cada `outbox.poll-interval` depois do fim do anterior:

```
transação
  select ... from outbox_event where published_at is null
    order by id limit :batch for update skip locked
  pra cada evento, em ordem:
    kafkaTemplate.send(topic, key, payload).get()       espera o ack
      ok    → published_at = agora; publica OutboxEventPublished
      falha → attempts + 1, last_error; para o lote
commit
```

- **`for update skip locked`:** a instância que pegou um evento trava a
  linha; a outra pula as travadas e pega as seguintes (RF4). Sem tabela de
  controle, sem eleição de líder.
- **Um por vez, esperando o ack:** mais simples que mandar o lote inteiro
  e conferir depois, e a ordem sai de graça. O custo (alguns ms por
  evento) não pesa no volume de uploads.
- **Transação aberta durante o envio:** as linhas ficam travadas enquanto
  o Kafka responde. Com o Kafka fora, o primeiro envio desiste em 5 s
  (`max.block.ms`), e o ciclo seguinte começa 2 s depois.
- **`StringSerializer` no producer:** o evento já está em JSON no banco e
  vai como está, pelo `KafkaTemplate<String, String>` do próprio Boot. Um
  template próprio como bean desligaria o do Boot
  (`@ConditionalOnMissingBean`), e nenhum outro código precisa do
  `JacksonJsonSerializer`: os testes que mandam evento direto usam um
  `KafkaProducer` cru. Até a T101, o `IngestionProducer` serializa o evento
  com o `JsonMapper` antes de mandar. (Achado da T002; o desenho original
  era um template próprio.)
- **Log:**
  - `DocumentQueuedListener`, `INFO` com `[documentId]`: `Evento publicado;
    documento na fila (esperou <tempo> no outbox)`.
  - Publicador, `DEBUG` por evento (tópico, partição, offset).
  - Falha: `WARN` no máximo uma vez por minuto enquanto o pendente mais
    antigo tiver mais de `outbox.warn-after`: `Kafka indisponível;
    pendentes no outbox: <n>, o mais antigo há <tempo>`. Na volta, `INFO`:
    `Publicação no Kafka retomada; pendentes no outbox: <n>`.
  - O `LoggingProducerListener` do Spring Kafka (o padrão do Boot) logaria
    um `ERROR` com o evento inteiro a cada tentativa, a cada ciclo, com o
    Kafka fora. Ele é trocado por um listener que não loga: quem registra a
    falha é o publicador. (Achado da D1.)
- **Payload:** o `Outbox.append` serializa com o `JsonMapper` do Boot
  (Jackson 3). O evento que chega ao consumidor tem que ser o mesmo de hoje
  (spec 006, RNF5): um teste lê o JSON publicado com o deserializador do
  consumidor.

## 7. Limpeza (RF8)

`OutboxCleaner`, a cada `outbox.cleanup-interval` (1 h):
`delete from outbox_event where published_at < :limite`, com limite =
agora − `outbox.retention` (7 dias). Pendente nunca é apagado (o
`published_at` é nulo). Log `INFO` com quantos saíram, quando sai algum.

## 8. API

| Método e caminho | Resposta |
| --- | --- |
| `POST /v1/documents` | Como hoje, mas `202` com o documento `RECEIVED`; não responde mais `503` por causa do Kafka. |
| `POST /v1/documents/{id}/reprocess` | Sem corpo. `202` com o documento (`RECEIVED`) e o `Location` dele. `404` não lê; `403` "Só quem enviou o documento pode reprocessá-lo"; `409` "O documento está <status>; só documento FAILED é reprocessado". |

## 9. Configuração

```yaml
spring:
  task:
    scheduling:
      shutdown:
        await-termination: true
        await-termination-period: 10s

outbox:
  # Intervalo entre o fim de um ciclo do publicador e o começo do próximo.
  poll-interval: 2s
  # Eventos lidos por ciclo.
  batch-size: 50
  # Pendente mais velho que isso vira WARN (Kafka fora por muito tempo).
  warn-after: 1m
  # Publicado mais velho que isso é apagado (spec 006, RF8).
  retention: 7d
  cleanup-interval: 1h
```

- O comentário do producer no `application.yml` muda: os 5 s de
  `max.block.ms` e `delivery.timeout.ms` deixam de prender a requisição e
  passam a ser o tempo de cada tentativa do publicador.
- Nos testes de integração, `poll-interval` de 100 ms.

## 10. Testes

| Critério | Tipo | Como |
| --- | --- | --- |
| A1 | Integração | Uma restrição `check` só pra chave de um documento, criada e apagada no teste, faz o insert do evento falhar de verdade: nem documento nem evento. Sem a restrição: documento `RECEIVED` e um evento. (Um `@MockitoSpyBean` mudaria a chave do cache de contexto e subiria outros containers.) |
| A2 | Integração | Upload → evento publicado e marcado, documento `QUEUED` e depois `INDEXED`. |
| A3 | Integração | O `KafkaOutageIntegrationTest` muda: Kafka pausado → `202`, `RECEIVED`, evento pendente com `attempts` > 0; Kafka de volta → `INDEXED`. |
| A4 | Integração + unitário | O mesmo evento gravado de novo no outbox depois do `INDEXED` (a republicação depois de uma queda): sai, e o documento continua `INDEXED`, com os mesmos trechos e o mesmo `updatedAt`. No unitário do publicador, o listener que lança desfaz a transação do lote. |
| A5 | Integração | Eventos num tópico de teste; dois ciclos do publicador ao mesmo tempo (duas threads, uma barreira): cada evento chega uma vez ao tópico. |
| A6 | Integração | Documento `FAILED` (dublê do embedding falhando) → reprocesso → `202`, `INDEXED`, `errorMessage` nulo. |
| A7 | Integração + `@WebMvcTest` | `404` alheio; `403` leitor não dono e sem dono; `409` `INDEXED`. |
| A8 | Integração | Publicado há 8 dias sai; publicado há 1 dia e pendente antigo ficam. |
| A9 | Integração | O teste do reenvio de `FAILED` (spec 001) continua passando, agora pelo outbox. |
| RNF5 | Integração | O JSON publicado vira o mesmo `DocumentUploadedEvent` no deserializador do consumidor. |
| ArchUnit | Unitário | `KafkaTemplate` só em `infrastructure.kafka`. |
| Unitários | Unitário | `DocumentUploadService` e `DocumentReprocessService` com o `DocumentEnqueuer` falso; ordem e parada do lote no publicador com o repositório e o template falsos. |

- O `IngestionProducerTest` e o `IngestionProducerIntegrationTest` saem.
  O contrato do evento (chave, tópico, campos, sem cabeçalho de tipo) foi
  pro `DocumentUploadedEventIntegrationTest`, que também lê com o
  deserializador do consumidor o JSON que passa pelo `jsonb` e o que a V5
  monta em SQL; a falha rápida com o Kafka fora, pros testes do publicador
  e o A3.

## 11. Ordem de trabalho (base do `tasks.md`)

| Bloco | Tasks |
| --- | --- |
| T0 Outbox | T001 V4, `OutboxRepository`, `Outbox`, propriedades; T002 `OutboxPublisher` (lote, parada, WARN, `OutboxEventPublished`), A5; T003 `OutboxCleaner`, A8. |
| T1 Upload pelo outbox | T101 `DocumentEnqueuer`, upload e reenvio pelo outbox, `DocumentQueuedListener`, saem o producer e o `503`, regra do ArchUnit (A1–A4, A9, RNF5). |
| T2 Reprocesso | T201 serviço, controller, `403` e `409` (A6, A7). |
| T3 Demo e fechamento | T301 `demo.http` (status do upload e parte 8), README, arquitetura; T302 D1 e D2; T303 revisão, versão 0.6.0. |

## 12. Operação e demo

- **Parte 8 do `demo.http`:** `docker compose stop kafka`, upload do
  recorte 702 (`202`, `RECEIVED`), o `WARN` no log depois de um minuto,
  `docker compose start kafka`, o documento até `INDEXED`. Depois o
  reprocesso: subir com `GEMINI_API_KEY` errada, upload → `FAILED`; subir
  com a certa, `POST .../reprocess` → `INDEXED`; reprocesso por outra
  pessoa (`403`) e de documento `INDEXED` (`409`).
- **Consulta útil:** `select id, topic, message_key, created_at,
  published_at, attempts, last_error from outbox_event order by id desc
  limit 20;`

## 13. Riscos

- **Consulta a cada 2 s:** com a tabela vazia, o índice parcial responde
  sem ler nada; o custo é uma ida ao banco por ciclo. Aceito; o CDC fica no
  ADR 0013 como a saída se isso pesar.
- **Até um intervalo de atraso:** o evento espera até 2 s pra sair. Se a
  latência um dia importar, a evolução está no backlog: acordar o
  publicador logo depois do commit do upload, com o polling lento só de
  rede de segurança.
- **Kafka fora por muito tempo:** os eventos se acumulam na tabela, sem
  perda; o `WARN` avisa. Com o Kafka de volta, saem 50 a cada ciclo.
- **Evento repetido:** a queda entre publicar e confirmar republica.
  Coberto pela idempotência do consumidor (A4).
- **Um evento que nunca sai trava os de trás** (*head-of-line blocking*):
  o lote para no primeiro erro pra manter a ordem, então um evento com
  falha permanente (mensagem grande demais pro broker, por exemplo) seria
  tentado pra sempre, segurando todos os outros. O evento de hoje é
  pequeno e de formato fixo, e a falha que se espera é o Kafka fora, que é
  de todos. O `attempts` e o `last_error` na tabela e o `WARN` mostram o
  caso; a saída seria tirar o evento da fila depois de N tentativas (uma
  DLQ do outbox), junto com a DLQ do backlog. (Revisão da T303.)
- **Transação longa no lote:** até 5 s com o Kafka fora, travando só as
  linhas do lote. Os uploads gravam linhas novas e não esperam.
