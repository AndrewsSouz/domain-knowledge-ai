package com.domainknowledge.infrastructure.ai.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.domainknowledge.infrastructure.ai.config.EmbeddingProperties;
import com.domainknowledge.infrastructure.ai.config.GeminiProperties;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingQuotaExhaustedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingRequestException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingUnavailableException;
import com.domainknowledge.infrastructure.ai.model.EmbeddingPurpose;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Adaptador do Gemini contra um servidor HTTP simulado. Os corpos de erro
 * em {@code gemini/} são respostas reais guardadas na T001 (o da cota do
 * dia, derivado do de cota por minuto; plan 002 §15).
 */
class GeminiEmbeddingIntegrationTest {

    private static final String API_KEY = "test-api-key";
    private static final String URL =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-embedding-2:batchEmbedContents";

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final GeminiEmbeddingIntegration gemini = new GeminiEmbeddingIntegration(builder,
            GeminiProperties.builder()
                    .apiKey(API_KEY)
                    .baseUrl(URI.create("https://generativelanguage.googleapis.com/v1beta"))
                    .embeddingModel("gemini-embedding-2")
                    .build(),
            EmbeddingProperties.builder()
                    .dimensions(3)
                    .batchSize(20)
                    .requestsPerMinute(90)
                    .tokensPerMinute(27_000)
                    .maxRateLimitRetries(5)
                    .build());

    @Test
    void sendsOneContentPerTextWithTheDocumentPrefixAndTheKeyInTheHeader() {
        // A chave só no cabeçalho: a URL esperada é exata, sem "?key=".
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", API_KEY))
                .andExpect(jsonPath("$.requests.length()").value(2))
                .andExpect(jsonPath("$.requests[0].model").value("models/gemini-embedding-2"))
                .andExpect(jsonPath("$.requests[0].outputDimensionality").value(3))
                .andExpect(jsonPath("$.requests[0].content.parts.length()").value(1))
                .andExpect(jsonPath("$.requests[0].content.parts[0].text").value("title: none | text: Reembolso de táxi."))
                .andExpect(jsonPath("$.requests[1].content.parts[0].text").value("title: none | text: Hospedagem."))
                .andRespond(withSuccess("""
                        {"embeddings": [{"values": [0.1, 0.2, 0.3]}, {"values": [0.4, 0.5, 0.6]}]}
                        """, MediaType.APPLICATION_JSON));

        List<float[]> vectors = gemini.embed(List.of("Reembolso de táxi.", "Hospedagem."), EmbeddingPurpose.DOCUMENT);

        assertThat(vectors).hasSize(2);
        assertThat(vectors.get(0)).containsExactly(0.1f, 0.2f, 0.3f);
        assertThat(vectors.get(1)).containsExactly(0.4f, 0.5f, 0.6f);
        server.verify();
    }

    @Test
    void marksAQuestionWithTheQueryPrefix() {
        server.expect(requestTo(URL))
                .andExpect(jsonPath("$.requests[0].content.parts[0].text")
                        .value("task: search result | query: como funciona trample?"))
                .andRespond(withSuccess("""
                        {"embeddings": [{"values": [0.1, 0.2, 0.3]}]}
                        """, MediaType.APPLICATION_JSON));

        assertThat(gemini.embed(List.of("como funciona trample?"), EmbeddingPurpose.QUERY)).hasSize(1);
        server.verify();
    }

    @Test
    void emptyBatchDoesNotCallTheProvider() {
        assertThat(gemini.embed(List.of(), EmbeddingPurpose.DOCUMENT)).isEmpty();
        server.verify();
    }

    @Test
    void rateLimitPerMinuteBecomesAWaitWithTheRetryInfoDelay() {
        respondWith(HttpStatus.TOO_MANY_REQUESTS, "rate-limit-per-minute.json");

        assertThatThrownBy(this::embedOne)
                .isInstanceOfSatisfying(EmbeddingRateLimitedException.class,
                        e -> assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(34)));
    }

    @Test
    void rateLimitWithoutRetryInfoWaitsTheWholeWindow() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"error": {"code": 429, "message": "Resource exhausted", "status": "RESOURCE_EXHAUSTED"}}
                        """));

        assertThatThrownBy(this::embedOne)
                .isInstanceOfSatisfying(EmbeddingRateLimitedException.class,
                        e -> assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(60)));
    }

    @Test
    void dailyQuotaIsRecognizedByTheQuotaId() {
        // A10 no adaptador: mesmo 429, cota com "PerDay" no id.
        respondWith(HttpStatus.TOO_MANY_REQUESTS, "quota-per-day.json");

        assertThatThrownBy(this::embedOne)
                .isInstanceOf(EmbeddingQuotaExhaustedException.class)
                .hasMessageContaining("Cota diária");
    }

    @Test
    void serverErrorMeansUnavailable() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(this::embedOne)
                .isInstanceOf(EmbeddingUnavailableException.class)
                .hasMessageContaining("503");
    }

    @Test
    void timeoutMeansUnavailable() {
        server.expect(requestTo(URL)).andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertThatThrownBy(this::embedOne).isInstanceOf(EmbeddingUnavailableException.class);
    }

    @Test
    void invalidKeyIsARejectedRequestWithoutTheKeyInTheMessage() {
        // O Gemini responde 400 com API_KEY_INVALID, não 401 (T001).
        respondWith(HttpStatus.BAD_REQUEST, "invalid-api-key.json");

        assertThatThrownBy(this::embedOne)
                .isInstanceOf(EmbeddingRequestException.class)
                .hasMessageContaining("GEMINI_API_KEY")
                .hasMessageNotContaining(API_KEY);
    }

    @Test
    void otherClientErrorsAreRejectedRequestsWithTheProviderMessage() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"error": {"code": 400, "message": "Request contains an invalid argument.", "status": "INVALID_ARGUMENT"}}
                        """));

        assertThatThrownBy(this::embedOne)
                .isInstanceOf(EmbeddingRequestException.class)
                .hasMessageContaining("400")
                .hasMessageContaining("invalid argument");
    }

    @Test
    void responseThatDoesNotMatchTheRequestIsRejected() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"embeddings": [{"values": [0.1, 0.2, 0.3]}]}
                """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> gemini.embed(List.of("um", "dois"), EmbeddingPurpose.DOCUMENT))
                .isInstanceOf(EmbeddingRequestException.class)
                .hasMessageContaining("1 vetores para 2 textos");
    }

    @Test
    void vectorOfAnotherDimensionIsRejected() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"embeddings": [{"values": [0.1, 0.2]}]}
                """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(this::embedOne)
                .isInstanceOf(EmbeddingRequestException.class)
                .hasMessageContaining("2 dimensões, esperado 3");
    }

    @Test
    void reportsTheConfiguredModel() {
        assertThat(gemini.model()).isEqualTo("gemini-embedding-2");
    }

    private void respondWith(HttpStatus status, String bodyFile) {
        server.expect(requestTo(URL)).andRespond(withStatus(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ClassPathResource("gemini/" + bodyFile)));
    }

    private List<float[]> embedOne() {
        return gemini.embed(List.of("texto"), EmbeddingPurpose.DOCUMENT);
    }
}
