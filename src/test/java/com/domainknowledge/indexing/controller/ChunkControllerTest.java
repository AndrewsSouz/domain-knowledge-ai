package com.domainknowledge.indexing.controller;

import static com.domainknowledge.support.IngestionFixtures.TEST_CALLER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.domainknowledge.document.exception.DocumentNotFoundException;
import com.domainknowledge.indexing.model.Chunk;
import com.domainknowledge.indexing.service.ChunkQueryService;
import com.domainknowledge.support.WebMvcGatewayIdentity;
import java.util.List;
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

/** Camada web dos trechos (spec 002, A11): página, 404 e parâmetros inválidos. */
@WebMvcTest(ChunkController.class)
@Import(WebMvcGatewayIdentity.class)
class ChunkControllerTest {

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    ChunkQueryService chunks;

    @Test
    void returnsAPageOfChunks() {
        UUID id = UUID.randomUUID();
        Chunk chunk = Chunk.builder().index(0).content("Política de Viagens").pageStart(1).pageEnd(2).build();
        when(chunks.findByDocument(id, TEST_CALLER, 0, 20)).thenReturn(new PageImpl<>(List.of(chunk), PageRequest.of(0, 20), 1));

        MvcTestResult result = mvc.get().uri("/v1/documents/{id}/chunks", id).exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.content[0].index").isEqualTo(0);
        assertThat(result).bodyJson().extractingPath("$.content[0].content").isEqualTo("Política de Viagens");
        assertThat(result).bodyJson().extractingPath("$.content[0].pageStart").isEqualTo(1);
        assertThat(result).bodyJson().extractingPath("$.content[0].pageEnd").isEqualTo(2);
        assertThat(result).bodyJson().extractingPath("$.page.totalElements").isEqualTo(1);
    }

    @Test
    void passesThePageAndSize() {
        UUID id = UUID.randomUUID();
        when(chunks.findByDocument(id, TEST_CALLER, 3, 5)).thenReturn(new PageImpl<>(List.of()));

        assertThat(mvc.get().uri("/v1/documents/{id}/chunks?page=3&size=5", id).exchange()).hasStatusOk();
        verify(chunks).findByDocument(id, TEST_CALLER, 3, 5);
    }

    @Test
    void unknownDocumentAnswers404AsProblemDetails() {
        UUID id = UUID.randomUUID();
        when(chunks.findByDocument(id, TEST_CALLER, 0, 20)).thenThrow(new DocumentNotFoundException(id));

        MvcTestResult result = mvc.get().uri("/v1/documents/{id}/chunks", id).exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Documento não encontrado");
    }

    @Test
    void invalidIdOrPageSizeAnswers400() {
        UUID id = UUID.randomUUID();
        assertThat(mvc.get().uri("/v1/documents/nao-e-uuid/chunks").exchange()).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.get().uri("/v1/documents/{id}/chunks?size=101", id).exchange())
                .hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.get().uri("/v1/documents/{id}/chunks?page=-1", id).exchange())
                .hasStatus(HttpStatus.BAD_REQUEST);
    }
}
