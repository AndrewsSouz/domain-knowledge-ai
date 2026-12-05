---
id: "006"
slug: resiliencia
titulo: "Fatia 6 — Resiliência da indexação"
versao: "0.6.2"
status: congelada
criada_em: 2026-12-05
revisada_em: 2026-12-05
implementacao: "0.6.0"
---

> Escopo da fatia 6 do `docs/roadmap.md`. Alterações de escopo sobem a versão
> deste arquivo e entram no `CHANGELOG.md`. Arquitetura em
> `docs/arquitetura.md`; decisões em `docs/adr/`.

# Fatia 6 — Resiliência da indexação

## 1. Objetivo

Hoje o upload grava o documento no Postgres e, na mesma requisição, publica
o evento no Kafka e espera a confirmação (spec 001). São duas gravações em
sistemas diferentes sem uma transação que cubra as duas:

- **Kafka fora do ar:** o documento fica `RECEIVED`, a API responde `503`,
  e o único jeito de seguir é reenviar o arquivo (spec 001, RF8).
- **Timeout que não é falha:** o producer desiste por timeout, mas a
  mensagem chegou ao broker. A API diz que falhou e o documento é indexado
  mesmo assim (spec 001, A8; `docs/arquitetura.md` §6).

E um documento que vai pra `FAILED` (cota do provedor acabou, chave
errada, provedor fora) só volta pra fila com o reenvio do mesmo arquivo,
que já está guardado no storage.

Esta fatia resolve as duas coisas:

1. **Outbox:** o evento é gravado no Postgres, na mesma transação do
   documento, e publicado no Kafka depois, por um publicador separado. O
   upload não depende mais do Kafka no ar.
2. **Reprocessar:** o dono pede pra indexar de novo um documento `FAILED`,
   sem reenviar o arquivo.

Termos usados daqui pra frente:

- **Dual write:** gravar o mesmo fato em dois sistemas sem uma transação
  que cubra os dois; uma das gravações pode dar certo e a outra não.
- **Outbox** (*transactional outbox*): tabela no banco da aplicação onde o
  evento é gravado junto com a mudança que o gerou, na mesma transação. Ou
  os dois ficam gravados, ou nenhum.
- **Publicador** (*relay*): o processo que lê os eventos pendentes do
  outbox, publica no Kafka e marca como publicados.
- **Pelo menos uma vez** (*at-least-once*): todo evento é publicado, mas
  pode ser publicado mais de uma vez (o publicador cai entre publicar e
  marcar). Quem consome tem que aguentar a repetição (idempotência, spec
  001, RF6).
- **Polling:** consultar a tabela de tempos em tempos procurando trabalho.

## 2. Fora do escopo

Novas tentativas sem bloquear a partição e DLQ; nova versão de documento;
retomar a indexação de onde parou; reprocessar vários documentos de uma
vez; publicar pelo log de transações do Postgres (CDC, Debezium). Ficam no
backlog do `docs/roadmap.md`. As 3 tentativas de hoje na indexação (spec
001, RF7) continuam como estão.

## 3. Requisitos funcionais

**RF1 — Evento na transação do documento.** O upload grava o documento e o
evento no Postgres, na mesma transação, e não chama o Kafka. Responde
`202` mesmo com o Kafka fora do ar. Se a transação falha, não fica nem
documento nem evento. Substitui o RF8 da spec 001: o upload não responde
mais `503` por causa do Kafka.

**RF2 — Publicação.** Um publicador separado publica os eventos pendentes,
na ordem em que foram gravados, e marca cada um como publicado. Com o
Kafka fora, o evento continua pendente e é publicado quando o Kafka volta,
sem ninguém reenviar nada. O documento vai de `RECEIVED` pra `QUEUED`
quando o evento dele é publicado.

**RF3 — Pelo menos uma vez.** Se a aplicação cai entre publicar e marcar,
o evento é publicado de novo na próxima subida. O documento é indexado uma
vez só: o consumidor já ignora o evento de documento `INDEXED` ou `FAILED`
(spec 001, RF6), e os trechos têm id determinístico.

**RF4 — Uma publicação por evento.** Com mais de uma instância da
aplicação, cada evento pendente é publicado por uma só de cada vez.

**RF5 — Reprocessar.** O dono pede o reprocesso de um documento `FAILED`
(`POST /v1/documents/{id}/reprocess`, `202` com o documento): o documento
volta pra `RECEIVED` sem o `errorMessage`, ganha um evento novo pelo outbox
(RF1) e segue o fluxo normal até `INDEXED` ou `FAILED`. O arquivo é o que
já está no storage.

**RF6 — Quem reprocessa.**
- Documento que a pessoa não lê → `404`, igual a um id que não existe
  (spec 004).
- Documento que a pessoa lê, mas não é dela → `403`.
- Documento dela que não está `FAILED` → `409`, dizendo o status atual.
- Documento sem dono (os de antes da 0.4.0) → `403`: ninguém reprocessa
  pela API.

**RF7 — Reenvio do arquivo.** Reenviar o mesmo arquivo de um documento
`FAILED` continua reenfileirando (spec 001, RF2), agora pelo outbox. Um
documento `RECEIVED` já tem o evento esperando no outbox: o reenvio
responde `200` com o documento, como nos outros estados do caminho
(`QUEUED`, `PROCESSING`, `INDEXED`), sem evento novo. Os documentos que
ficaram `RECEIVED` antes do outbox (a publicação falhou no upload) ganham
o evento na migration.

**RF8 — Limpeza.** Evento publicado há mais tempo que um prazo
configurável é apagado do outbox. Evento pendente nunca é apagado.

## 4. Requisitos não funcionais

- **RNF1** Sem serviço novo no `docker compose`: o outbox é uma tabela do
  Postgres (migration Flyway nova) e o publicador roda dentro da
  aplicação.
- **RNF2** Em condições normais, o evento é publicado em poucos segundos
  depois do upload (um ciclo do polling, configurável). A indexação leva
  de segundos a minutos; esse atraso não aparece pra quem envia, que já
  recebeu o `202`.
- **RNF3** A ordem por documento se mantém: a chave da mensagem continua
  sendo o id do documento.
- **RNF4** O log mostra a publicação de cada evento com o `[documentId]` e
  quanto tempo ele esperou no outbox; evento pendente há mais de 1 minuto
  vira `WARN` (Kafka fora por muito tempo). Métricas ficam pra fatia 7.
- **RNF5** O evento publicado é o mesmo de hoje (`DocumentUploadedEvent`):
  o consumidor não muda.

## 5. Critérios de aceite

Automáticos (viram teste):

- **A1** Upload → documento e evento pendente gravados; uma falha forçada
  ao gravar o evento desfaz o documento também.
- **A2** Evento pendente → publicado, marcado, documento `QUEUED` e depois
  `INDEXED`.
- **A3** Kafka fora no upload → `202`, documento `RECEIVED`, evento
  pendente; com o Kafka de volta, o evento é publicado e o documento
  termina `INDEXED`, sem reenvio. Substitui o A8 da spec 001.
- **A4** Evento publicado e não marcado (queda simulada) → publicado de
  novo; o documento termina `INDEXED` com os trechos uma vez só.
- **A5** Dois publicadores ao mesmo tempo → cada evento publicado uma vez
  por ciclo.
- **A6** Reprocesso de documento `FAILED` do dono → `202`; termina
  `INDEXED` sem upload, com o `errorMessage` limpo.
- **A7** Reprocesso: documento alheio → `404`; de outra pessoa que ela lê
  → `403`; sem dono → `403`; dela, não `FAILED` → `409`.
- **A8** Limpeza: evento publicado mais velho que o prazo é apagado;
  pendente e publicado recente ficam.
- **A9** Reenvio do arquivo de documento `FAILED` → volta pra fila pelo
  outbox e termina `INDEXED` (spec 001, A9).

Demo (roteiro manual), com o recorte 702:

- **D1** Com o Kafka parado (`docker compose stop kafka`), upload → `202`,
  documento `RECEIVED`, `WARN` do evento pendente no log depois de 1
  minuto; o Kafka volta → o evento é publicado e o documento termina
  `INDEXED`.
- **D2** Documento `FAILED` de verdade (aplicação com uma chave do
  embedding inválida); subir de novo com a chave certa e reprocessar →
  `INDEXED`, sem reenviar o arquivo.

## 6. Decisões propostas (o plan detalha)

1. **Outbox no Postgres com polling, sem CDC** (vira ADR): o publicador é
   um agendamento dentro da aplicação que lê os pendentes travando as
   linhas sem esperar pelas travadas (`for update skip locked`), o que
   resolve o RF4. O CDC (Debezium lendo o log do Postgres) não precisa de
   polling e é o padrão em produção grande, mas pede o Kafka Connect e
   mais um container numa máquina de 7,6 GB. O contra do polling (consulta
   constante ao banco e até um intervalo de atraso) fica escrito no ADR.
2. **`QUEUED` quando o evento é publicado:** o status continua dizendo
   onde o documento está (`RECEIVED` = esperando o Kafka; `QUEUED` = no
   Kafka). Um documento `RECEIVED` há muito tempo aponta o Kafka fora.
3. **Reprocesso só pelo dono, um documento por vez**, no mesmo padrão do
   upload (só o dono decide sobre o documento). Reprocessar em lote fica
   no backlog.
4. **Documento sem dono não é reprocessável pela API.** São só os da demo
   de antes da 0.4.0; seguem existindo, mas não ganham comando novo.
5. **Eventos publicados apagados depois de 7 dias**, configurável: dá pra
   investigar uma semana de publicação sem a tabela crescer pra sempre.
6. **DLQ e nova versão de documento ficam no backlog.** As mensagens
   malformadas já não travam a partição (o consumidor usa o
   `ErrorHandlingDeserializer`), e as 3 tentativas de hoje continuam.

## 7. Em aberto (o plan responde)

1. **Tabela do outbox:** colunas (tópico, chave, evento em `jsonb`, datas
   de criação e publicação, tentativas) e índices.
2. **Intervalo do polling e tamanho do lote.**
3. **Falha ao publicar um evento no meio do lote:** parar o lote (mantém a
   ordem) ou pular e seguir.
4. **O que acontece com o `EventPublishException` e o `503`** de hoje, e
   com o A8 e a parte 2 do `docs/demo.http`.
5. **Agendamento:** `@Scheduled` do Spring ou outra forma, e o que acontece
   no desligamento com um lote no meio.
