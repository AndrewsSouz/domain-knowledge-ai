-- Permissão por documento (spec 004): quem lê é o dono (uploaded_by) ou
-- quem participa de algum destes grupos. Nomes normalizados pela aplicação
-- (sem espaço nas pontas, minúsculas).
alter table document add column groups text[] not null default '{}';

-- Documentos anteriores à 0.4.0 não têm dono: ficam visíveis ao grupo
-- padrão, pra continuar na busca sem reindexar (spec 004, RF8).
update document set groups = '{todos}' where uploaded_by is null;

-- O filtro de leitura usa "groups && :grupos" (algum grupo em comum) e o
-- dono; os dois aparecem no JOIN da busca vetorial e na listagem.
create index idx_document_groups on document using gin (groups);
create index idx_document_uploaded_by on document (uploaded_by);

-- Duplicado por dono (spec 004, RF6): o mesmo arquivo enviado por outra
-- pessoa vira outro documento, sem revelar que o primeiro existe. Com
-- "nulls not distinct", dois documentos sem dono (os anteriores) com o
-- mesmo hash continuam barrados; sem isso, dois nulos contariam como
-- diferentes.
alter table document drop constraint uk_document_sha256;
alter table document add constraint uk_document_sha256_uploaded_by
    unique nulls not distinct (sha256, uploaded_by);
