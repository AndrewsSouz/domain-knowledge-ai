package com.domainknowledge.ingestion.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.domainknowledge.document.exception.DocumentNotFoundException;
import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.ingestion.exception.DocumentNotFailedException;
import com.domainknowledge.ingestion.exception.DocumentNotOwnedException;
import com.domainknowledge.ingestion.service.DocumentReprocessService;
import com.domainknowledge.shared.model.Caller;
import com.domainknowledge.support.DocumentFixtures;
import com.domainknowledge.support.WebMvcGatewayIdentity;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Camada web do reprocesso: 202 e os Problem Details de cada recusa (spec 006, A7). */
@WebMvcTest(DocumentReprocessController.class)
@Import(WebMvcGatewayIdentity.class)
class DocumentReprocessControllerTest {

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    DocumentReprocessService reprocessService;

    @Test
    void reprocessAnswers202WithTheDocumentAndItsLocation() {
        Document document = DocumentFixtures.documentIn(DocumentStatus.RECEIVED);
        when(reprocessService.reprocess(eq(document.getId()), any())).thenReturn(document);

        MvcTestResult result = reprocess(document.getId());

        assertThat(result).hasStatus(HttpStatus.ACCEPTED)
                .hasHeader("Location", "http://localhost/v1/documents/" + document.getId());
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("RECEIVED");
        verify(reprocessService).reprocess(document.getId(), Caller.builder().id("ana")
                .groups(Set.of("rh")).build());
    }

    @Test
    void unreadableDocumentAnswers404() {
        UUID id = UUID.randomUUID();
        when(reprocessService.reprocess(eq(id), any())).thenThrow(new DocumentNotFoundException(id));

        assertProblem(reprocess(id), id, HttpStatus.NOT_FOUND, "Documento não encontrado");
    }

    @Test
    void notTheOwnerAnswers403() {
        UUID id = UUID.randomUUID();
        when(reprocessService.reprocess(eq(id), any())).thenThrow(new DocumentNotOwnedException(id));

        assertProblem(reprocess(id), id, HttpStatus.FORBIDDEN, "Reprocesso não permitido");
    }

    @Test
    void notFailedAnswers409() {
        UUID id = UUID.randomUUID();
        when(reprocessService.reprocess(eq(id), any())).thenThrow(new DocumentNotFailedException(DocumentStatus.INDEXED));

        MvcTestResult result = reprocess(id);

        assertProblem(result, id, HttpStatus.CONFLICT, "Documento não reprocessável");
        assertThat(result).bodyJson().extractingPath("$.detail")
                .isEqualTo("O documento está INDEXED; só documento FAILED é reprocessado");
    }

    private MvcTestResult reprocess(UUID id) {
        return mvc.post().uri("/v1/documents/{id}/reprocess", id)
                .header("X-User-Id", "ana").header("X-User-Groups", "rh")
                .exchange();
    }

    private static void assertProblem(MvcTestResult result, UUID id, HttpStatus status, String title) {
        assertThat(result).hasStatus(status).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo(title);
        assertThat(result).bodyJson().extractingPath("$.instance").isEqualTo("/v1/documents/" + id + "/reprocess");
    }
}
