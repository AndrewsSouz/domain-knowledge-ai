-- Outbox (spec 006, ADR 0013): o evento é gravado aqui, na mesma transação
-- que grava ou muda o documento, e um publicador da aplicação manda pro
-- Kafka depois. O id sequencial dá a ordem de publicação.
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

-- Pendentes na ordem: o índice só tem os não publicados, e com a tabela em
-- dia a consulta do publicador não lê nada.
create index idx_outbox_event_pending on outbox_event (id) where published_at is null;

-- Limpeza dos publicados antigos (spec 006, RF8).
create index idx_outbox_event_published on outbox_event (published_at) where published_at is not null;
