package com.domainknowledge.ingestion.messaging;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.infrastructure.kafka.model.OutboxEventPublished;
import com.domainknowledge.ingestion.model.DocumentUploadedEvent;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Spec 006, RF2: o documento vira {@code QUEUED} quando o evento dele sai do outbox. */
class DocumentQueuedListenerTest {

    private static final Instant CREATED = Instant.parse("2026-12-05T12:00:00Z");

    private final DocumentLifecycle lifecycle = mock(DocumentLifecycle.class);
    private final DocumentQueuedListener listener = new DocumentQueuedListener(lifecycle);

    @Test
    void marksTheDocumentQueued() {
        UUID id = UUID.randomUUID();

        listener.onPublished(published(DocumentUploadedEvent.TOPIC, id.toString()));

        verify(lifecycle).markQueued(id);
    }

    @Test
    void ignoresOtherTopics() {
        listener.onPublished(published("outro-topico", UUID.randomUUID().toString()));

        verify(lifecycle, never()).markQueued(any());
    }

    private static OutboxEventPublished published(String topic, String key) {
        return OutboxEventPublished.builder()
                .topic(topic).key(key).createdAt(CREATED).publishedAt(CREATED.plusMillis(300)).build();
    }
}
