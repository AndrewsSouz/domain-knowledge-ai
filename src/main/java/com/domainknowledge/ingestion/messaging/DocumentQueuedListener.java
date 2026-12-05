package com.domainknowledge.ingestion.messaging;

import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.infrastructure.kafka.model.OutboxEventPublished;
import com.domainknowledge.ingestion.model.DocumentUploadedEvent;
import com.domainknowledge.shared.observability.LogContext;
import com.domainknowledge.shared.util.DurationFormat;
import java.time.Duration;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Quando o evento de um documento sai do outbox pro Kafka, o documento vira
 * {@code QUEUED} (spec 006, RF2). Roda dentro da transação do lote do
 * publicador: publicado e {@code QUEUED} confirmam juntos.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentQueuedListener {

    private final DocumentLifecycle lifecycle;

    @EventListener
    public void onPublished(OutboxEventPublished event) {
        if (!DocumentUploadedEvent.TOPIC.equals(event.topic())) {
            return;
        }
        UUID documentId = UUID.fromString(event.key());
        try (var logContext = LogContext.documentId(documentId)) {
            // false = o consumidor já pegou o documento; não volta pra trás.
            boolean queued = lifecycle.markQueued(documentId);
            log.info("Evento publicado; documento {} (esperou {} no outbox)",
                    queued ? "na fila" : "já com o consumidor",
                    DurationFormat.format(Duration.between(event.createdAt(), event.publishedAt())));
        }
    }
}
