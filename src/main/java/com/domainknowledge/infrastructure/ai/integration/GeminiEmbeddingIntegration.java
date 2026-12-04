package com.domainknowledge.infrastructure.ai.integration;

import com.domainknowledge.infrastructure.ai.config.EmbeddingProperties;
import com.domainknowledge.infrastructure.ai.config.GeminiProperties;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingQuotaExhaustedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingRequestException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingUnavailableException;
import com.domainknowledge.infrastructure.ai.model.EmbeddingPurpose;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.Builder;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Embeddings pelo Gemini, pela API REST (ADR 0007; plan 002 §6.2), sem SDK.
 *
 * <ul>
 *   <li>Um lote = um {@code batchEmbedContents}. Cada texto vai num pedido
 *       próprio, com o seu {@code content}: um {@code content} com vários
 *       textos geraria um vetor só, da junção.</li>
 *   <li>A chave vai no cabeçalho {@code x-goog-api-key}, nunca na URL (que
 *       aparece em log e em mensagem de erro).</li>
 *   <li>O {@code gemini-embedding-2} não aceita o campo {@code taskType}: se o
 *       texto é trecho ou pergunta vai como prefixo no próprio texto (spec
 *       002, RF4). O prefixo fica só aqui; o banco guarda o texto limpo.</li>
 *   <li>Erros da API viram as exceções de {@code infrastructure.ai.exception}
 *       (plan 002 §6.4), lidas dos corpos de verdade guardados na T001.</li>
 * </ul>
 */
public class GeminiEmbeddingIntegration implements EmbeddingIntegration {

    static final String DOCUMENT_PREFIX = "title: none | text: ";
    static final String QUERY_PREFIX = "task: search result | query: ";

    /** Sem {@code RetryInfo} no {@code 429}, espera a janela inteira do limite. */
    static final Duration DEFAULT_RETRY_AFTER = Duration.ofSeconds(60);

    private static final String RETRY_INFO = "type.googleapis.com/google.rpc.RetryInfo";
    private static final String QUOTA_FAILURE = "type.googleapis.com/google.rpc.QuotaFailure";
    private static final String ERROR_INFO = "type.googleapis.com/google.rpc.ErrorInfo";

    private final RestClient restClient;
    private final String model;
    private final int dimensions;

    /**
     * @param restClientBuilder builder com os timeouts já ligados (ou o
     *                          servidor simulado do teste)
     */
    public GeminiEmbeddingIntegration(
            RestClient.Builder restClientBuilder, GeminiProperties gemini, EmbeddingProperties embedding) {
        this.restClient = restClientBuilder
                .baseUrl(gemini.baseUrl().toString())
                .defaultHeader("x-goog-api-key", gemini.apiKey())
                .build();
        this.model = gemini.embeddingModel();
        this.dimensions = embedding.dimensions();
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public List<float[]> embed(List<String> texts, EmbeddingPurpose purpose) {
        if (texts.isEmpty()) {
            // A API responde 400 pra lote vazio.
            return List.of();
        }
        BatchRequest request = BatchRequest.builder()
                .requests(texts.stream().map(text -> embedRequest(prefix(purpose) + text)).toList())
                .build();
        BatchResponse response;
        try {
            response = restClient.post()
                    .uri("/models/{model}:batchEmbedContents", model)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(BatchResponse.class);
        } catch (RestClientResponseException e) {
            throw translate(e);
        } catch (ResourceAccessException e) {
            // Sem conexão ou sem resposta dentro do timeout.
            throw new EmbeddingUnavailableException("Provedor de embedding não respondeu: " + e.getMessage(), e);
        }
        return vectors(response, texts.size());
    }

    private EmbedRequest embedRequest(String text) {
        return EmbedRequest.builder()
                .model("models/" + model)
                .content(Content.builder().parts(List.of(Part.builder().text(text).build())).build())
                .outputDimensionality(dimensions)
                .build();
    }

    private static String prefix(EmbeddingPurpose purpose) {
        return switch (purpose) {
            case DOCUMENT -> DOCUMENT_PREFIX;
            case QUERY -> QUERY_PREFIX;
        };
    }

    private List<float[]> vectors(BatchResponse response, int expected) {
        List<ContentEmbedding> embeddings = response == null || response.embeddings() == null
                ? List.of()
                : response.embeddings();
        if (embeddings.size() != expected) {
            throw new EmbeddingRequestException("Provedor de embedding devolveu %d vetores para %d textos"
                    .formatted(embeddings.size(), expected));
        }
        return embeddings.stream().map(embedding -> {
            float[] values = embedding.values();
            if (values == null || values.length != dimensions) {
                throw new EmbeddingRequestException("Provedor de embedding devolveu vetor de %d dimensões, esperado %d"
                        .formatted(values == null ? 0 : values.length, dimensions));
            }
            return values;
        }).toList();
    }

    private static EmbeddingException translate(RestClientResponseException e) {
        ErrorBody error = errorBody(e);
        int status = e.getStatusCode().value();
        if (status == HttpStatus.TOO_MANY_REQUESTS.value()) {
            // A cota do dia e a do minuto voltam com o mesmo 429; quem diz qual
            // estourou é o id da cota no QuotaFailure.
            boolean perDay = details(error, QUOTA_FAILURE).stream()
                    .flatMap(detail -> detail.violations() == null ? Stream.empty() : detail.violations().stream())
                    .map(Violation::quotaId)
                    .anyMatch(quotaId -> quotaId != null && quotaId.contains("PerDay"));
            if (perDay) {
                return new EmbeddingQuotaExhaustedException();
            }
            return new EmbeddingRateLimitedException(
                    "Limite por minuto do provedor de embedding atingido", retryAfter(error), e);
        }
        if (e.getStatusCode().is5xxServerError()) {
            return new EmbeddingUnavailableException("Provedor de embedding respondeu " + status, e);
        }
        boolean invalidKey = details(error, ERROR_INFO).stream()
                .anyMatch(detail -> "API_KEY_INVALID".equals(detail.reason()));
        if (invalidKey) {
            return new EmbeddingRequestException("Chave da API do Gemini inválida; confira a GEMINI_API_KEY", e);
        }
        String message = error != null && error.message() != null ? error.message() : e.getStatusText();
        return new EmbeddingRequestException(
                "Provedor de embedding recusou o pedido (%d): %s".formatted(status, message), e);
    }

    /** Corpo de erro padrão do Google ({@code google.rpc.Status}); nulo se não for JSON. */
    private static ErrorBody errorBody(RestClientResponseException e) {
        try {
            ErrorResponse response = e.getResponseBodyAs(ErrorResponse.class);
            return response == null ? null : response.error();
        } catch (RuntimeException notJson) {
            return null;
        }
    }

    private static List<Detail> details(ErrorBody error, String type) {
        if (error == null || error.details() == null) {
            return List.of();
        }
        return error.details().stream().filter(detail -> type.equals(detail.type())).toList();
    }

    /** {@code RetryInfo.retryDelay} ("34s", "34.7s"), arredondado pra cima em segundos. */
    private static Duration retryAfter(ErrorBody error) {
        return details(error, RETRY_INFO).stream()
                .map(Detail::retryDelay)
                .filter(Objects::nonNull)
                .filter(delay -> delay.endsWith("s"))
                .findFirst()
                .map(delay -> {
                    try {
                        BigDecimal seconds = new BigDecimal(delay.substring(0, delay.length() - 1));
                        return Duration.ofSeconds(seconds.setScale(0, RoundingMode.CEILING).longValueExact());
                    } catch (ArithmeticException | NumberFormatException e) {
                        return DEFAULT_RETRY_AFTER;
                    }
                })
                .orElse(DEFAULT_RETRY_AFTER);
    }

    // Formato da API: https://ai.google.dev/api/embeddings

    @Builder
    private record BatchRequest(List<EmbedRequest> requests) {
    }

    @Builder
    private record EmbedRequest(String model, Content content, int outputDimensionality) {
    }

    @Builder
    private record Content(List<Part> parts) {
    }

    @Builder
    private record Part(String text) {
    }

    private record BatchResponse(List<ContentEmbedding> embeddings) {
    }

    private record ContentEmbedding(float[] values) {
    }

    private record ErrorResponse(ErrorBody error) {
    }

    private record ErrorBody(int code, String message, String status, List<Detail> details) {
    }

    /** Um item de {@code details}: cada tipo usa só alguns campos. */
    private record Detail(
            @JsonProperty("@type") String type,
            String reason,
            List<Violation> violations,
            String retryDelay) {
    }

    private record Violation(String quotaId) {
    }
}
