package com.domainknowledge.support;

import com.domainknowledge.ingestion.model.DocumentUploadedEvent;
import com.domainknowledge.shared.model.Caller;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/** Dados de teste para a ingestão. */
public final class IngestionFixtures {

    /** A pessoa padrão dos testes ({@link ApiClient#TEST_USER} no grupo {@link ApiClient#DEFAULT_GROUP}). */
    public static final Caller TEST_CALLER = Caller.builder()
            .id(ApiClient.TEST_USER)
            .groups(Set.of(ApiClient.DEFAULT_GROUP))
            .build();

    private IngestionFixtures() {
    }

    /** Evento completo de um documento novo, com horário fixo. */
    public static DocumentUploadedEvent uploadedEvent() {
        UUID documentId = UUID.randomUUID();
        return DocumentUploadedEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(DocumentUploadedEvent.EVENT_TYPE)
                .occurredAt(Instant.parse("2026-11-22T14:03:00Z"))
                .documentId(documentId)
                .version(1)
                .storageKey("documents/" + documentId + "/v1/original.pdf")
                .contentType("application/pdf")
                .sha256("b".repeat(64))
                .build();
    }
}
