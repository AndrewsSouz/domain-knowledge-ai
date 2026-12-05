package com.domainknowledge.infrastructure.ai.translator;

import com.domainknowledge.infrastructure.ai.exception.ChatException;
import com.domainknowledge.infrastructure.ai.exception.ChatQuotaExhaustedException;
import com.domainknowledge.infrastructure.ai.exception.ChatRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.ChatUnavailableException;
import com.domainknowledge.infrastructure.ai.model.GeminiErrorDetail;
import com.google.genai.errors.ApiException;
import com.google.genai.errors.GenAiIOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Erros do Gemini pelo SDK do Google (plan 003 §7.1). O
 * {@code GoogleGenAiChatModel} embrulha a exceção do SDK num
 * {@code RuntimeException}; a tradução desce a cadeia de causas até achar
 * uma do SDK.
 *
 * <ul>
 *   <li>{@code 429} com cota diária no {@code QuotaFailure} → cota do dia;
 *       senão, limite por minuto com o {@code retryDelay} do
 *       {@code RetryInfo}.</li>
 *   <li>{@code 5xx} e falha de rede ou timeout ({@link GenAiIOException}) →
 *       indisponível.</li>
 *   <li>Outros {@code 4xx} (chave inválida, modelo errado) → indisponível pro
 *       cliente, com o motivo no log: é configuração da aplicação.</li>
 * </ul>
 */
@Slf4j
@RequiredArgsConstructor
public class GeminiChatErrorTranslator implements ChatErrorTranslator {

    private static final int MAX_CAUSE_DEPTH = 20;

    private final Duration defaultRetryAfter;

    @Override
    public Optional<ChatException> translate(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof ApiException api) {
                return Optional.of(translate(api, error));
            }
            if (current instanceof GenAiIOException) {
                log.warn("Gemini não respondeu: {}", cause(current));
                return Optional.of(new ChatUnavailableException(error));
            }
            current = current.getCause();
        }
        return Optional.empty();
    }

    private ChatException translate(ApiException api, Throwable error) {
        List<GeminiErrorDetail> details = GeminiErrorReader.fromSdkMessage(api.message());
        if (api.code() == 429) {
            if (GeminiErrorReader.isDailyQuota(details)) {
                log.warn("Cota diária do Gemini esgotada");
                return new ChatQuotaExhaustedException(error);
            }
            return new ChatRateLimitedException(
                    GeminiErrorReader.retryDelay(details).orElse(defaultRetryAfter), error);
        }
        if (api.code() >= 500) {
            log.warn("Gemini respondeu {}: {}", api.code(), firstLine(api.message()));
            return new ChatUnavailableException(error);
        }
        if (GeminiErrorReader.isInvalidKey(details)) {
            log.error("Chave da API do Gemini inválida; confira a GEMINI_API_KEY");
        } else {
            log.error("Gemini recusou o pedido ({}: {}); confira o modelo e as propriedades spring.ai.google.genai.*",
                    api.code(), firstLine(api.message()));
        }
        return new ChatUnavailableException(error);
    }

    /**
     * A primeira linha da mensagem do provedor, sem os detalhes. O status em
     * texto ({@code api.status()}) vem vazio no HTTP/2, que não manda a frase.
     */
    private static String firstLine(String message) {
        if (message == null || message.isBlank()) {
            return "(sem mensagem)";
        }
        return message.lines().findFirst().orElse("").strip();
    }

    /**
     * "Failed to execute HTTP request" não diz nada; a causa diz (timeout,
     * conexão recusada...). A direta, e não a raiz: no timeout, a raiz é o
     * "Canceled" do OkHttp cancelando a chamada.
     */
    private static String cause(Throwable error) {
        return error.getCause() == null ? String.valueOf(error.getMessage()) : error.getCause().toString();
    }
}
