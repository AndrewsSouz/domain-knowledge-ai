# ADR 0013 — Outbox no Postgres, publicado por polling

- **Status:** aceito
- **Data:** 2026-12-05
- **Spec:** 006-resiliencia §6, item 1; RF1 a RF4

## Contexto

O upload grava o documento no Postgres e publica o evento no Kafka. São dois
sistemas sem uma transação que cubra os dois (*dual write*): com o Kafka
fora, o documento fica `RECEIVED` e a API responde `503`; e um timeout do
producer não garante que a mensagem não chegou, então a API pode dizer que
falhou enquanto o documento é indexado (`docs/arquitetura.md` §6).

O evento tem que sair se, e só se, o documento foi gravado, e o upload não
deveria depender do Kafka estar no ar.

## Decisão

- O evento é gravado numa tabela do Postgres (`outbox_event`), **na mesma
  transação** que grava ou muda o documento. A requisição não chama o
  Kafka.
- Um **publicador dentro da aplicação** lê os eventos pendentes de tempos
  em tempos (polling), publica no Kafka, espera a confirmação e marca cada
  um como publicado. Lê com `for update skip locked`, pra que duas
  instâncias não peguem o mesmo evento.
- A entrega é **pelo menos uma vez**: se a aplicação cai entre publicar e
  marcar, o evento sai de novo. O consumidor já é idempotente (status e
  versão do documento).
- O outbox é genérico (tópico, chave, JSON) e fica em
  `infrastructure/kafka`. Só ele usa o `KafkaTemplate`, e o
  `ArchitectureTest` trava isso.

## Alternativas consideradas

- **CDC com Debezium:** o Debezium lê o log de transações do Postgres (WAL)
  e publica o que entra na tabela, sem polling e com menos atraso. É o
  caminho em produção com volume alto. Pede o Kafka Connect e mais um
  container, numa máquina de desenvolvimento de 7,6 GB, e mais uma peça
  pra configurar e explicar. Se o polling pesar, é pra cá que se vai, e a
  tabela continua a mesma.
- **Transação do Kafka junto com a do banco:** o Kafka tem transações, mas
  elas não se juntam à do Postgres numa só; seria preciso coordenar as
  duas (duas fases), com o mesmo problema em outro lugar.
- **Publicar depois do commit** (`@TransactionalEventListener`): tira o
  evento de dentro da transação, mas se a aplicação cair entre o commit e a
  publicação, o evento se perde. É o dual write de novo, só mais raro.
- **Continuar como está:** o `503` e o reenvio do arquivo funcionam, mas
  deixam a correção com quem enviou e não resolvem o timeout ambíguo.

## Consequências

- O upload responde `202` com o Kafka fora; o documento fica `RECEIVED` até
  o evento sair e vira `QUEUED` na publicação.
- Uma consulta ao banco a cada ciclo (2 s) e até um ciclo de atraso
  entre o upload e o Kafka.
- Mais uma tabela, com limpeza dos eventos publicados (7 dias).
- Evento repetido no tópico é possível e esperado; todo consumidor novo
  tem que ser idempotente.
- O lote para no primeiro erro, pra manter a ordem: um evento que falhasse
  sempre seguraria os de trás. A falha que se espera é o Kafka fora, que é
  de todos; a tentativa e o erro ficam na tabela, e o log avisa.
