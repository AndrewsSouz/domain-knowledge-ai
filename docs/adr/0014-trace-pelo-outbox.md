# ADR 0014 — Trace do upload atravessando o outbox

- **Status:** proposto
- **Data:** 2026-12-05
- **Spec:** 007-acabamento §6, decisão 4

## Contexto

Um trace segue uma operação pelo sistema enquanto o contexto dele (o id do
trace e o do span atual) passa de uma etapa pra outra: na mesma thread,
pelo contexto da thread; entre serviços, por um cabeçalho (o `traceparent`
do padrão W3C, no HTTP e na mensagem do Kafka).

Desde o ADR 0013, o upload não publica no Kafka: grava o evento no outbox,
na transação do documento, e um agendamento publica depois, em outra
thread, às vezes minutos depois (Kafka fora). O contexto do trace do
upload fica na thread da requisição e acaba com ela. O publicador mandaria
a mensagem com o contexto do próprio ciclo, e a indexação começaria um
trace sem ligação com o upload que a causou.

## Decisão

O contexto do trace viaja junto com o evento. O `Outbox` grava o
`traceparent` do span atual numa coluna do `outbox_event`; o publicador,
pra cada evento, abre um span filho desse contexto e publica dentro dele,
e a observação do `KafkaTemplate` põe o `traceparent` no cabeçalho da
mensagem. O consumidor continua o mesmo trace. Do upload ao `INDEXED`, um
trace só, e o span do publicador mostra quanto o evento esperou no outbox.

## Alternativas consideradas

- **Trace novo no publicador, com um link pro do upload:** o padrão
  OpenTelemetry pra trabalho em lote (um ciclo publica vários eventos de
  uploads diferentes). Mais fiel ao lote, mas o caminho do documento fica
  em dois traces, e o Jaeger mostra o link sem juntar os dois na mesma
  linha do tempo. Aqui o lote é detalhe: cada evento é de um documento, e
  a pergunta de quem investiga é "o que aconteceu com este upload".
- **`traceparent` dentro do JSON do evento:** misturaria rastreio com o
  contrato do evento, que o consumidor lê, e mudaria o evento publicado
  (contra a spec 006, RNF5). Na coluna, o evento continua o mesmo.
- **Não ligar os traces:** a indexação continua rastreada, mas achar o
  trace dela a partir do upload depende de procurar pelo id do documento
  no log.

## Consequências

- Uma coluna nova (`trace_parent`, nula) no `outbox_event`, por migration.
  Eventos sem contexto (os da V5, o reprocesso sem tracing) publicam num
  trace novo, como antes.
- O trace do upload pode durar minutos ou horas (Kafka fora): a ferramenta
  mostra o buraco entre a requisição e a publicação, que é justamente o
  que aconteceu.
- `infrastructure.kafka` passa a usar o `Tracer` e o `Propagator` do
  Micrometer Tracing (abstração, não o SDK do OpenTelemetry direto).
