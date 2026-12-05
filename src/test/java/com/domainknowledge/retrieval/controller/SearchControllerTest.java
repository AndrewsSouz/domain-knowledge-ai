package com.domainknowledge.retrieval.controller;

import static com.domainknowledge.support.IngestionFixtures.TEST_CALLER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.domainknowledge.indexing.model.SimilarChunk;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingQuotaExhaustedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingUnavailableException;
import com.domainknowledge.retrieval.exception.InvalidSearchException;
import com.domainknowledge.retrieval.model.SearchRequest;
import com.domainknowledge.retrieval.model.SearchResult;
import com.domainknowledge.retrieval.service.RetrievalService;
import com.domainknowledge.shared.model.Caller;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.WebMvcGatewayIdentity;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Camada web da busca (spec 002, A12): resposta, 400 do pedido e 503 do provedor. */
@WebMvcTest(SearchController.class)
@Import(WebMvcGatewayIdentity.class)
class SearchControllerTest {

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    RetrievalService search;

    @Test
    void returnsTheResults() {
        UUID documentId = UUID.randomUUID();
        SimilarChunk chunk = SimilarChunk.builder()
                .documentId(documentId).documentTitle("Regras 702").chunkIndex(9)
                .content("702.19. Trample").pageStart(7).pageEnd(8).score(0.83)
                .build();
        when(search.search(SearchRequest.builder().query("como funciona trample?").topK(5).build(), TEST_CALLER))
                .thenReturn(SearchResult.builder().results(List.of(chunk)).build());

        MvcTestResult result = post("""
                {"query": "como funciona trample?", "topK": 5}""");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.results[0].documentId").isEqualTo(documentId.toString());
        assertThat(result).bodyJson().extractingPath("$.results[0].documentTitle").isEqualTo("Regras 702");
        assertThat(result).bodyJson().extractingPath("$.results[0].chunkIndex").isEqualTo(9);
        assertThat(result).bodyJson().extractingPath("$.results[0].pageStart").isEqualTo(7);
        assertThat(result).bodyJson().extractingPath("$.results[0].score").isEqualTo(0.83);
    }

    /** Spec 004, RF4: a pessoa dos cabeçalhos chega à busca, com os grupos normalizados. */
    @Test
    void searchesAsWhoIsAsking() {
        Caller ana = Caller.builder().id("ana").groups(Set.of("rh")).build();
        when(search.search(SearchRequest.builder().query("bônus").build(), ana))
                .thenReturn(SearchResult.builder().results(List.of()).build());

        MvcTestResult result = mvc.post().uri("/v1/search").contentType(MediaType.APPLICATION_JSON)
                .header(ApiClient.USER_HEADER, "ana").header(ApiClient.GROUPS_HEADER, " RH ")
                .content("""
                        {"query": "bônus"}""")
                .exchange();

        assertThat(result).hasStatusOk();
        verify(search).search(SearchRequest.builder().query("bônus").build(), ana);
    }

    @Test
    void topKIsOptional() {
        when(search.search(SearchRequest.builder().query("trample").build(), TEST_CALLER))
                .thenReturn(SearchResult.builder().results(List.of()).build());

        MvcTestResult result = post("""
                {"query": "trample"}""");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.results").asArray().isEmpty();
    }

    @Test
    void blankOrMissingQueryAnswers400() {
        assertThat(post("""
                {"query": "   "}""")).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(post("{}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(post("não é json")).hasStatus(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(search);
    }

    /** O {@code detail} diz o que está errado, com a mensagem do campo. */
    @Test
    void blankQueryExplainsTheProblem() {
        MvcTestResult result = post("""
                {"query": ""}""");

        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Pedido inválido");
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("A pergunta (query) não pode ficar vazia");
    }

    @Test
    void queryTooLongAnswers400() {
        String query = "a".repeat(SearchRequest.MAX_QUERY_LENGTH + 1);

        MvcTestResult result = post("{\"query\": \"" + query + "\"}");

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.detail")
                .isEqualTo("A pergunta (query) passa do limite de 2000 caracteres");
        verifyNoInteractions(search);
    }

    @Test
    void topKOutOfRangeAnswers400WithTheLimit() {
        when(search.search(any(), any())).thenThrow(new InvalidSearchException("O topK deve ficar entre 1 e 20"));

        MvcTestResult result = post("""
                {"query": "trample", "topK": 21}""");

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("O topK deve ficar entre 1 e 20");
    }

    /** O provedor no limite por minuto: {@code 503} com {@code Retry-After} arredondado pra cima. */
    @Test
    void rateLimitedProviderAnswers503WithRetryAfter() {
        when(search.search(any(), any())).thenThrow(
                new EmbeddingRateLimitedException("limite", Duration.ofMillis(34_200)));

        MvcTestResult result = post("""
                {"query": "trample"}""");

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE).hasHeader(HttpHeaders.RETRY_AFTER, "35");
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Provedor de embedding no limite");
    }

    @Test
    void exhaustedQuotaAnswers503() {
        when(search.search(any(), any())).thenThrow(new EmbeddingQuotaExhaustedException());

        MvcTestResult result = post("""
                {"query": "trample"}""");

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Cota do provedor de embedding esgotada");
    }

    @Test
    void unavailableProviderAnswers503() {
        when(search.search(any(), any())).thenThrow(new EmbeddingUnavailableException("503 do provedor"));

        assertThat(post("""
                {"query": "trample"}""")).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
    }

    /**
     * Spec 004, A1: a cadeia de segurança vale no recorte também. O cabeçalho
     * em branco substitui o da identidade padrão.
     */
    @Test
    void withoutTheGatewayIdentityIs401() {
        MvcTestResult result = mvc.post().uri("/v1/search").header("X-User-Id", " ")
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"query": "trample"}""").exchange();

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Requisição sem identificação");
        verifyNoInteractions(search);
    }

    private MvcTestResult post(String body) {
        return mvc.post().uri("/v1/search").contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }
}
