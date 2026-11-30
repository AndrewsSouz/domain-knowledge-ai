-- pgvector: tipo "vector" e operadores de distância (ADR 0003).
create extension if not exists vector;

-- Trecho (chunk) de um documento indexado, com o embedding (ADR 0008).
-- Só existe trecho de documento INDEXED: os trechos e o status são gravados
-- na mesma transação (spec 002, RF5).
create table chunk (
    -- UUID v3 de "documentId:version:index": reprocessar gera os mesmos ids.
    id               uuid         primary key,
    document_id      uuid         not null references document (id) on delete cascade,
    document_version integer      not null,
    chunk_index      integer      not null,
    content          text         not null,
    -- Páginas de onde o trecho veio (PDF); nulas no DOCX.
    page_start       integer,
    page_end         integer,
    -- 768 posições (ADR 0007); outra dimensão exige migration e reindexação.
    embedding        vector(768)  not null,
    -- Modelo que gerou o vetor: vetores de modelos diferentes não se comparam.
    embedding_model  varchar(100) not null,
    created_at       timestamptz  not null,
    constraint uk_chunk_document_version_index unique (document_id, document_version, chunk_index)
);

-- Índice aproximado (HNSW) pela distância de cosseno, o operador <=> da busca.
create index idx_chunk_embedding on chunk using hnsw (embedding vector_cosine_ops);
