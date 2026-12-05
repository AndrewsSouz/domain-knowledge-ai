package com.domainknowledge.support;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.model.NewDocument;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.indexing.model.NewChunk;
import com.domainknowledge.indexing.repository.ChunkRepository;
import com.domainknowledge.infrastructure.ai.integration.FakeEmbeddingIntegration;
import com.domainknowledge.infrastructure.ai.model.EmbeddingPurpose;
import java.time.Instant;
import java.util.List;

/** Dados de teste para trechos. */
public final class ChunkFixtures {

    private static final FakeEmbeddingIntegration FAKE = new FakeEmbeddingIntegration(768);

    private ChunkFixtures() {
    }

    /**
     * Documento gravado direto, sem upload nem Kafka, com um trecho de texto
     * {@code content} e o vetor do embedding fake (o mesmo da aplicação nos
     * testes: a pergunta com o mesmo texto acha o trecho com score 1).
     *
     * @param status {@code PROCESSING} (trecho gravado no meio do
     *               processamento) ou {@code INDEXED}
     */
    public static Document documentWithChunk(DocumentLifecycle lifecycle, ChunkRepository chunks,
            NewDocument data, String content, DocumentStatus status) {
        Document document = lifecycle.register(data);
        lifecycle.claimForProcessing(document.getId());
        chunks.insertAll(List.of(NewChunk.builder()
                .documentId(document.getId()).documentVersion(1).index(0).content(content)
                .embedding(FAKE.embed(List.of(content), EmbeddingPurpose.DOCUMENT).getFirst())
                .embeddingModel(FAKE.model())
                .build()), Instant.now());
        if (status == DocumentStatus.INDEXED) {
            lifecycle.markIndexed(document.getId());
        }
        return document;
    }
}
