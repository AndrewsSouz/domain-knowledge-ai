package com.domainknowledge.indexing.messaging;

import com.domainknowledge.indexing.service.DocumentIndexingService;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingInterruptedException;
import com.domainknowledge.ingestion.model.DocumentUploadedEvent;
import com.domainknowledge.shared.observability.LogContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Só recebe o evento e delega; não toca no banco. Grupo {@code indexing} (plan 001 §7). */
@Slf4j
@Component
@RequiredArgsConstructor
class IngestionConsumer {

    static final String GROUP_ID = "indexing";

    private final DocumentIndexingService indexingService;

    @KafkaListener(topics = DocumentUploadedEvent.TOPIC, groupId = GROUP_ID)
    void onDocumentUploaded(DocumentUploadedEvent event) {
        try (var logContext = LogContext.documentId(event.documentId())) {
            log.info("Evento {} recebido", event.eventId());
            try {
                indexingService.index(event);
            } catch (EmbeddingInterruptedException e) {
                // Desligamento no meio de uma espera (plan 002 §9). A exceção sobe
                // e a mensagem volta na próxima subida; a marca de interrupção
                // não: quem para o container é o Spring Kafka, e com ela marcada
                // o cliente do Kafka falha ao fechar ("Error while stopping the
                // container", visto na D2).
                Thread.interrupted();
                log.info("Indexação interrompida pelo desligamento; o evento volta na próxima subida");
                throw e;
            }
        }
    }
}
