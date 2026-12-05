package com.domainknowledge.infrastructure.ai.translator;

import com.domainknowledge.infrastructure.ai.exception.ChatException;
import com.domainknowledge.infrastructure.ai.exception.ChatQuotaExhaustedException;
import com.domainknowledge.infrastructure.ai.exception.ChatRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.ChatUnavailableException;
import com.openai.core.http.Headers;
import com.openai.errors.OpenAIIoException;
import com.openai.errors.OpenAIServiceException;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Erros do SDK oficial da OpenAI, que o Spring AI usa pra OpenAI e pra
 * qualquer API compatível (aqui, o Groq; plan 003 §7.1). O
 * {@code OpenAiChatModel} não embrulha a exceção, mas a tradução desce a
 * cadeia de causas mesmo assim.
 *
 * <ul>
 *   <li>{@code 429} de cota do dia → cota esgotada. A OpenAI manda o
 *       {@code code} {@code insufficient_quota}; o Groq diz na mensagem
 *       "requests per day (RPD)" ou "tokens per day (TPD)".</li>
 *   <li>Outro {@code 429} → limite, com a espera do header
 *       {@code retry-after-ms} ou {@code retry-after}.</li>
 *   <li>{@code 5xx} e falha de rede ou timeout → indisponível.</li>
 *   <li>Outros {@code 4xx} (chave inválida, modelo errado) → indisponível,
 *       com o motivo no log.</li>
 * </ul>
 */
@Slf4j
@RequiredArgsConstructor
public class OpenAiChatErrorTranslator implements ChatErrorTranslator {

    private static final int MAX_CAUSE_DEPTH = 20;

    private final Duration defaultRetryAfter;

    @Override
    public Optional<ChatException> translate(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof OpenAIServiceException service) {
                return Optional.of(translate(service, error));
            }
            if (current instanceof OpenAIIoException io) {
                log.warn("Provedor do LLM (API da OpenAI) não respondeu: {}",
                        io.getCause() == null ? io.getMessage() : io.getCause().toString());
                return Optional.of(new ChatUnavailableException(error));
            }
            current = current.getCause();
        }
        return Optional.empty();
    }

    private ChatException translate(OpenAIServiceException service, Throwable error) {
        int status = service.statusCode();
        String message = String.valueOf(service.getMessage());
        if (status == 429) {
            if (isDailyQuota(service, message)) {
                log.warn("Cota diária do provedor do LLM esgotada: {}", message);
                return new ChatQuotaExhaustedException(error);
            }
            return new ChatRateLimitedException(retryAfter(service.headers()), error);
        }
        if (status >= 500) {
            log.warn("Provedor do LLM respondeu {}", message);
            return new ChatUnavailableException(error);
        }
        log.error("Provedor do LLM recusou o pedido ({}); confira a chave e as propriedades spring.ai.openai.*",
                message);
        return new ChatUnavailableException(error);
    }

    private static boolean isDailyQuota(OpenAIServiceException service, String message) {
        return service.code().filter("insufficient_quota"::equals).isPresent()
                || message.toLowerCase(Locale.ROOT).contains("per day");
    }

    /** {@code retry-after-ms} (OpenAI) é mais preciso; {@code retry-after} vem em segundos. */
    private Duration retryAfter(Headers headers) {
        Optional<Duration> millis = first(headers, "retry-after-ms")
                .flatMap(value -> parse(value).map(ms -> Duration.ofMillis((long) Math.ceil(ms))));
        return millis.or(() -> first(headers, "retry-after")
                        .flatMap(value -> parse(value).map(s -> Duration.ofMillis((long) Math.ceil(s * 1000)))))
                .filter(duration -> !duration.isNegative())
                .orElse(defaultRetryAfter);
    }

    private static Optional<String> first(Headers headers, String name) {
        return headers.values(name).stream().findFirst();
    }

    private static Optional<Double> parse(String value) {
        try {
            return Optional.of(Double.parseDouble(value.strip()));
        } catch (NumberFormatException httpDate) {
            // Retry-After também pode ser uma data; aí vale a espera padrão.
            return Optional.empty();
        }
    }
}
