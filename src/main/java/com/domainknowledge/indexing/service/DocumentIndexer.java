package com.domainknowledge.indexing.service;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.indexing.model.NewChunk;
import java.util.List;

/**
 * O trabalho de indexar um documento: do arquivo original aos trechos com
 * embedding, prontos pra gravar ({@link EmbeddingIndexer}). Não grava nada:
 * quem grava, junto com o {@code INDEXED}, é o {@link ChunkWriter}.
 *
 * <p>Precisa poder ser repetido sem efeito duplicado: o Kafka entrega "pelo
 * menos uma vez", e um documento em {@code PROCESSING} é processado de novo
 * depois de uma queda (spec 001, RF6).
 */
public interface DocumentIndexer {

    /**
     * @return os trechos do documento, na ordem, cada um com o vetor
     * @throws RuntimeException se não deu pra indexar; o error handler do
     *         Kafka decide se tenta de novo
     */
    List<NewChunk> index(Document document);
}
