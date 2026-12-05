-- Contexto do trace de quem gravou o evento (spec 007, RF6; ADR 0014): o
-- cabeçalho W3C traceparent (00-<trace id>-<span id>-<flags>, 55
-- caracteres). O publicador continua esse trace, e o upload, a publicação e
-- a indexação ficam num trace só. Nulo nos eventos sem trace (os de antes,
-- os da V5).
alter table outbox_event add column trace_parent varchar(55);
