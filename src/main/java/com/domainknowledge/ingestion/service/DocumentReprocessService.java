package com.domainknowledge.ingestion.service;

import com.domainknowledge.document.exception.DocumentNotFoundException;
import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.service.DocumentQueryService;
import com.domainknowledge.ingestion.exception.DocumentNotFailedException;
import com.domainknowledge.ingestion.exception.DocumentNotOwnedException;
import com.domainknowledge.shared.model.Caller;
import com.domainknowledge.shared.observability.LogContext;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Reprocesso de um documento {@code FAILED} sem reenviar o arquivo (spec 006,
 * RF5 e RF6): o arquivo é o que já está no storage, e o documento volta pra
 * fila pelo outbox, como no reenvio.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentReprocessService {

    private final DocumentQueryService documents;
    private final DocumentEnqueuer enqueuer;

    /**
     * @return o documento, já {@code RECEIVED}
     * @throws DocumentNotFoundException  a pessoa não lê o documento (ou ele não existe)
     * @throws DocumentNotOwnedException  a pessoa lê, mas não enviou (ou o documento não tem dono)
     * @throws DocumentNotFailedException o documento não está {@code FAILED}
     */
    public Document reprocess(UUID id, Caller caller) {
        try (var logContext = LogContext.documentId(id)) {
            Document document = documents.getReadable(id, caller);
            if (!caller.id().equals(document.getUploadedBy())) {
                throw new DocumentNotOwnedException(id);
            }
            if (document.getStatus() != DocumentStatus.FAILED || !enqueuer.requeue(id)) {
                // Lido de novo: outro pedido pode ter reenfileirado entre a leitura e agora.
                throw new DocumentNotFailedException(documents.getById(id).getStatus());
            }
            log.info("Reprocesso pedido; documento de volta pra fila (o erro era: {})", document.getErrorMessage());
            return documents.getById(id);
        }
    }
}
