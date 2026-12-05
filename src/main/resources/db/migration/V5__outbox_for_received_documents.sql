-- Documentos que ficaram RECEIVED antes do outbox (a publicação no Kafka
-- falhou no upload) ganham o evento aqui. Daqui pra frente, todo documento
-- RECEIVED tem o evento dele no outbox, e o reenvio do arquivo responde 200
-- sem publicar de novo (spec 006 v0.6.2, RF7). O JSON segue o contrato do
-- DocumentUploadedEvent.
insert into outbox_event (topic, message_key, payload, created_at)
select 'document-uploaded',
       d.id::text,
       jsonb_build_object(
           'eventId', gen_random_uuid(),
           'eventType', 'DOCUMENT_UPLOADED',
           'occurredAt', to_char(now() at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
           'documentId', d.id,
           'version', d.version,
           'storageKey', d.storage_key,
           'contentType', d.content_type,
           'sha256', d.sha256),
       now()
  from document d
 where d.status = 'RECEIVED'
 order by d.created_at;
