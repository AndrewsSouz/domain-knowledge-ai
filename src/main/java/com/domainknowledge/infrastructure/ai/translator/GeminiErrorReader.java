package com.domainknowledge.infrastructure.ai.translator;

import com.domainknowledge.infrastructure.ai.model.GeminiErrorDetail;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lê os detalhes de um erro do Gemini, iguais no embedding (corpo HTTP) e no
 * LLM (mensagem do SDK): qual cota estourou, quanto esperar, se a chave é
 * inválida. Fica num lugar só pra que os dois decidam do mesmo jeito.
 */
public final class GeminiErrorReader {

    public static final String RETRY_INFO = "type.googleapis.com/google.rpc.RetryInfo";
    public static final String QUOTA_FAILURE = "type.googleapis.com/google.rpc.QuotaFailure";
    public static final String ERROR_INFO = "type.googleapis.com/google.rpc.ErrorInfo";

    /** Onde a mensagem de erro do SDK do Google começa a listar os detalhes. */
    private static final String SDK_DETAILS_MARKER = "\nDetails: ";

    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private GeminiErrorReader() {
    }

    /**
     * A cota do dia e a do minuto voltam com o mesmo {@code 429}; quem diz qual
     * estourou é o id da cota no {@code QuotaFailure}
     * ({@code ...PerDay...} ou {@code ...PerMinute...}).
     */
    public static boolean isDailyQuota(List<GeminiErrorDetail> details) {
        return ofType(details, QUOTA_FAILURE).stream()
                .flatMap(detail -> detail.violations() == null ? Stream.<GeminiErrorDetail.Violation>empty() : detail.violations().stream())
                .map(GeminiErrorDetail.Violation::quotaId)
                .anyMatch(quotaId -> quotaId != null && quotaId.contains("PerDay"));
    }

    /** {@code RetryInfo.retryDelay} ("34s", "34.7s"), arredondado pra cima em segundos. */
    public static Optional<Duration> retryDelay(List<GeminiErrorDetail> details) {
        return ofType(details, RETRY_INFO).stream()
                .map(GeminiErrorDetail::retryDelay)
                .filter(Objects::nonNull)
                .filter(delay -> delay.endsWith("s"))
                .findFirst()
                .flatMap(GeminiErrorReader::seconds);
    }

    public static boolean isInvalidKey(List<GeminiErrorDetail> details) {
        return ofType(details, ERROR_INFO).stream()
                .anyMatch(detail -> "API_KEY_INVALID".equals(detail.reason()));
    }

    /**
     * Os detalhes de dentro da mensagem de uma exceção do SDK do Google: depois
     * de {@code Details:}, um JSON por linha. Linha que não é JSON é ignorada;
     * mensagem sem detalhes dá lista vazia.
     */
    public static List<GeminiErrorDetail> fromSdkMessage(String message) {
        if (message == null) {
            return List.of();
        }
        int start = message.lastIndexOf(SDK_DETAILS_MARKER);
        if (start < 0) {
            return List.of();
        }
        List<GeminiErrorDetail> details = new ArrayList<>();
        for (String line : message.substring(start + SDK_DETAILS_MARKER.length()).split("\n")) {
            try {
                details.add(JSON.readValue(line.strip(), GeminiErrorDetail.class));
            } catch (JacksonException notJson) {
                // Detalhe em texto livre: não diz nada sobre cota.
            }
        }
        return details;
    }

    private static List<GeminiErrorDetail> ofType(List<GeminiErrorDetail> details, String type) {
        if (details == null) {
            return List.of();
        }
        return details.stream().filter(detail -> type.equals(detail.type())).toList();
    }

    private static Optional<Duration> seconds(String delay) {
        try {
            BigDecimal seconds = new BigDecimal(delay.substring(0, delay.length() - 1));
            return Optional.of(Duration.ofSeconds(seconds.setScale(0, RoundingMode.CEILING).longValueExact()));
        } catch (ArithmeticException | NumberFormatException e) {
            return Optional.empty();
        }
    }
}
