package com.domainknowledge.ingestion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.domainknowledge.document.exception.DocumentNotFoundException;
import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.service.DocumentQueryService;
import com.domainknowledge.ingestion.exception.DocumentNotFailedException;
import com.domainknowledge.ingestion.exception.DocumentNotOwnedException;
import com.domainknowledge.shared.model.Caller;
import com.domainknowledge.support.DocumentFixtures;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** Quem reprocessa e o quê (spec 006, RF5 e RF6). */
class DocumentReprocessServiceTest {

    private static final Caller ANA = Caller.builder().id("ana").groups(Set.of("rh")).build();

    private final DocumentQueryService documents = mock(DocumentQueryService.class);
    private final DocumentEnqueuer enqueuer = mock(DocumentEnqueuer.class);
    private final DocumentReprocessService service = new DocumentReprocessService(documents, enqueuer);

    @Test
    void failedDocumentOfTheOwnerGoesBackToTheQueue() {
        Document failed = owned("ana", DocumentStatus.FAILED);
        Document received = owned("ana", DocumentStatus.RECEIVED);
        when(documents.getReadable(failed.getId(), ANA)).thenReturn(failed);
        when(enqueuer.requeue(failed.getId())).thenReturn(true);
        when(documents.getById(failed.getId())).thenReturn(received);

        assertThat(service.reprocess(failed.getId(), ANA)).isSameAs(received);
    }

    @Test
    void documentTheCallerCannotReadIsNotFound() {
        UUID id = UUID.randomUUID();
        when(documents.getReadable(id, ANA)).thenThrow(new DocumentNotFoundException(id));

        assertThatThrownBy(() -> service.reprocess(id, ANA)).isInstanceOf(DocumentNotFoundException.class);
        verify(enqueuer, never()).requeue(any());
    }

    @Test
    void readerWhoIsNotTheOwnerIsForbidden() {
        Document failed = owned("bia", DocumentStatus.FAILED);
        when(documents.getReadable(failed.getId(), ANA)).thenReturn(failed);

        assertThatThrownBy(() -> service.reprocess(failed.getId(), ANA))
                .isInstanceOf(DocumentNotOwnedException.class)
                .hasMessageStartingWith("Só quem enviou o documento pode reprocessá-lo");
        verify(enqueuer, never()).requeue(any());
    }

    /** Os documentos de antes da 0.4.0 não têm dono: ninguém reprocessa pela API. */
    @Test
    void documentWithoutOwnerIsForbidden() {
        Document failed = owned(null, DocumentStatus.FAILED);
        when(documents.getReadable(failed.getId(), ANA)).thenReturn(failed);

        assertThatThrownBy(() -> service.reprocess(failed.getId(), ANA)).isInstanceOf(DocumentNotOwnedException.class);
    }

    @Test
    void documentNotFailedIsAConflict() {
        Document indexed = owned("ana", DocumentStatus.INDEXED);
        when(documents.getReadable(indexed.getId(), ANA)).thenReturn(indexed);
        when(documents.getById(indexed.getId())).thenReturn(indexed);

        assertThatThrownBy(() -> service.reprocess(indexed.getId(), ANA))
                .isInstanceOf(DocumentNotFailedException.class)
                .hasMessage("O documento está INDEXED; só documento FAILED é reprocessado");
        verify(enqueuer, never()).requeue(any());
    }

    /** Outro pedido reenfileirou entre a leitura e o UPDATE condicional. */
    @Test
    void lostRaceIsAConflictWithTheCurrentStatus() {
        Document failed = owned("ana", DocumentStatus.FAILED);
        when(documents.getReadable(failed.getId(), ANA)).thenReturn(failed);
        when(enqueuer.requeue(failed.getId())).thenReturn(false);
        when(documents.getById(failed.getId())).thenReturn(owned("ana", DocumentStatus.QUEUED));

        assertThatThrownBy(() -> service.reprocess(failed.getId(), ANA))
                .isInstanceOf(DocumentNotFailedException.class)
                .hasMessageStartingWith("O documento está QUEUED");
    }

    private static Document owned(String owner, DocumentStatus status) {
        Document document = DocumentFixtures.documentIn(status);
        ReflectionTestUtils.setField(document, "uploadedBy", owner);
        return document;
    }
}
