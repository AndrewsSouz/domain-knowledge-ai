package com.domainknowledge.document.controller;

import static com.domainknowledge.support.DocumentFixtures.documentIn;
import static com.domainknowledge.support.IngestionFixtures.TEST_CALLER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.domainknowledge.document.exception.DocumentNotFoundException;
import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.service.DocumentQueryService;
import com.domainknowledge.shared.model.Caller;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.DocumentFixtures;
import com.domainknowledge.support.WebMvcGatewayIdentity;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Camada web da leitura: documento, 404 em Problem Details (A7), paginação e quem pede. */
@WebMvcTest(DocumentController.class)
@Import(WebMvcGatewayIdentity.class)
class DocumentControllerTest {

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    DocumentQueryService documents;

    @Test
    void returnsTheDocument() {
        Document document = documentIn(DocumentStatus.FAILED);
        when(documents.getReadable(document.getId(), TEST_CALLER)).thenReturn(document);

        MvcTestResult result = mvc.get().uri("/v1/documents/{id}", document.getId()).exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("FAILED");
        assertThat(result).bodyJson().extractingPath("$.errorMessage").isEqualTo(DocumentFixtures.ERROR_MESSAGE);
        assertThat(result).bodyJson().extractingPath("$.createdAt").isEqualTo("2026-11-22T14:03:00Z");
    }

    /** Spec 004, RF7: a resposta mostra o dono e os grupos. */
    @Test
    void returnsTheOwnerAndTheGroups() {
        Document document = Document.received(DocumentFixtures.ownedBy("ana", "financeiro", "rh"),
                DocumentFixtures.CREATED_AT);
        when(documents.getReadable(document.getId(), TEST_CALLER)).thenReturn(document);

        MvcTestResult result = mvc.get().uri("/v1/documents/{id}", document.getId()).exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.uploadedBy").isEqualTo("ana");
        assertThat(result).bodyJson().extractingPath("$.groups").asArray().containsExactly("financeiro", "rh");
    }

    @Test
    void unknownIdAnswers404AsProblemDetails() {
        UUID id = UUID.randomUUID();
        when(documents.getReadable(id, TEST_CALLER)).thenThrow(new DocumentNotFoundException(id));

        MvcTestResult result = mvc.get().uri("/v1/documents/{id}", id).exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Documento não encontrado");
        assertThat(result).bodyJson().extractingPath("$.instance").isEqualTo("/v1/documents/" + id);
    }

    /** Spec 004: a pessoa dos cabeçalhos chega ao serviço, com os grupos normalizados. */
    @Test
    void passesWhoIsAskingToTheService() {
        Caller ana = Caller.builder().id("ana").groups(Set.of("rh")).build();
        when(documents.list(eq(ana), eq(null), anyInt(), anyInt())).thenReturn(new PageImpl<>(List.of()));

        assertThat(mvc.get().uri("/v1/documents")
                .header(ApiClient.USER_HEADER, "ana").header(ApiClient.GROUPS_HEADER, " RH ").exchange())
                .hasStatusOk();
        verify(documents).list(ana, null, 0, 20);
    }

    @Test
    void invalidIdAnswers400() {
        assertThat(mvc.get().uri("/v1/documents/nao-e-uuid").exchange()).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void listsAPageFilteredByStatus() {
        Document document = documentIn(DocumentStatus.QUEUED);
        when(documents.list(TEST_CALLER, DocumentStatus.QUEUED, 0, 20))
                .thenReturn(new PageImpl<>(List.of(document), PageRequest.of(0, 20), 1));

        MvcTestResult result = mvc.get().uri("/v1/documents?status=QUEUED").exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.content[0].id").isEqualTo(document.getId().toString());
        assertThat(result).bodyJson().extractingPath("$.page.totalElements").isEqualTo(1);
        assertThat(result).bodyJson().extractingPath("$.page.size").isEqualTo(20);
    }

    @Test
    void listWithoutFilterAsksForAllStatuses() {
        when(documents.list(eq(TEST_CALLER), eq(null), anyInt(), anyInt())).thenReturn(new PageImpl<>(List.of()));

        assertThat(mvc.get().uri("/v1/documents?page=2&size=5").exchange()).hasStatusOk();
        verify(documents).list(TEST_CALLER, null, 2, 5);
    }

    @Test
    void invalidStatusOrPageSizeAnswers400() {
        assertThat(mvc.get().uri("/v1/documents?status=DELETED").exchange()).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.get().uri("/v1/documents?size=101").exchange()).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.get().uri("/v1/documents?page=-1").exchange()).hasStatus(HttpStatus.BAD_REQUEST);
    }
}
