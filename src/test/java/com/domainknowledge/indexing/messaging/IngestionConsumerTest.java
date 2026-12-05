package com.domainknowledge.indexing.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.domainknowledge.indexing.service.DocumentIndexingService;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingInterruptedException;
import com.domainknowledge.ingestion.model.DocumentUploadedEvent;
import com.domainknowledge.support.IngestionFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A interrupção pelo desligamento sobe sem deixar a thread marcada (spec 002; plan 002 §9). */
class IngestionConsumerTest {

    private final DocumentIndexingService indexingService = mock(DocumentIndexingService.class);
    private final IngestionConsumer consumer = new IngestionConsumer(indexingService);

    @AfterEach
    void clearInterruptFlag() {
        Thread.interrupted();
    }

    /**
     * Desligamento no meio da indexação: a exceção sobe pro error handler (a
     * mensagem volta), mas a thread do container sai sem a marca de
     * interrupção, pro cliente do Kafka fechar limpo.
     */
    @Test
    void interruptionGoesUpWithoutLeavingTheThreadInterrupted() {
        DocumentUploadedEvent event = IngestionFixtures.uploadedEvent();
        doAnswer(invocation -> {
            Thread.currentThread().interrupt();
            throw new EmbeddingInterruptedException(new InterruptedException());
        }).when(indexingService).index(event);

        assertThatThrownBy(() -> consumer.onDocumentUploaded(event))
                .isInstanceOf(EmbeddingInterruptedException.class);
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }
}
