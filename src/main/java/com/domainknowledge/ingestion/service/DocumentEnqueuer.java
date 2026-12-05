package com.domainknowledge.ingestion.service;

import com.domainknowledge.document.exception.DuplicateDocumentException;
import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.NewDocument;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.document.service.DocumentQueryService;
import com.domainknowledge.infrastructure.kafka.service.Outbox;
import com.domainknowledge.ingestion.model.DocumentUploadedEvent;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Põe o documento na fila: muda o documento e grava o evento no outbox na
 * mesma transação (spec 006, RF1; ADR 0013). Ou os dois ficam, ou nenhum. O
 * {@code OutboxPublisher} manda o evento pro Kafka depois.
 *
 * <p>Classe à parte do {@link DocumentUploadService} porque a transação é só
 * "documento + evento": o storage vem antes, fora dela, e o duplicado por
 * corrida é tratado depois que ela é desfeita (no Postgres, um erro de
 * {@code unique} aborta a transação).
 */
@Service
@Transactional
@RequiredArgsConstructor
public class DocumentEnqueuer {

    private final DocumentLifecycle lifecycle;
    private final DocumentQueryService documents;
    private final Outbox outbox;
    private final Clock clock;

    /**
     * Registra o documento em {@code RECEIVED} com o evento dele.
     *
     * @throws DuplicateDocumentException o mesmo dono registrou o mesmo arquivo
     *                                    antes; nada fica gravado
     */
    public Document registerAndEnqueue(NewDocument data) {
        Document document = lifecycle.register(data);
        append(document);
        return document;
    }

    /**
     * {@code FAILED → RECEIVED}, sem o erro, com um evento novo: o reenvio do
     * arquivo (spec 006, RF7) e o reprocesso (RF5).
     *
     * @return {@code false} se o documento não estava mais {@code FAILED}
     *         (outra requisição reenfileirou antes)
     */
    public boolean requeue(UUID id) {
        if (!lifecycle.resetFailed(id)) {
            return false;
        }
        append(documents.getById(id));
        return true;
    }

    private void append(Document document) {
        outbox.append(DocumentUploadedEvent.TOPIC, document.getId().toString(),
                DocumentUploadedEvent.of(document, clock.instant()));
    }
}
