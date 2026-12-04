package com.domainknowledge.infrastructure.ai.translator;

import com.domainknowledge.infrastructure.ai.exception.ChatException;
import com.domainknowledge.infrastructure.ai.exception.ChatRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.ChatUnavailableException;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClientResponseException;

/**
 * Tradutor de reserva, pra provedor sem tradutor próprio (spec 003, RNF6):
 * sempre responde. Só reconhece o que é comum aos módulos HTTP do Spring AI.
 *
 * <ul>
 *   <li>{@link RestClientResponseException} {@code 429} → limite, com o
 *       header {@code Retry-After} em segundos (sem ele, a espera
 *       padrão).</li>
 *   <li>Exceção do Spring AI com a mensagem começando por {@code 429} (o
 *       formato {@code "429 - corpo"} do tratador de erro HTTP do Spring
 *       AI) → limite, com a espera padrão: o header se perdeu no caminho.</li>
 *   <li>Qualquer outra coisa → indisponível. Sem saber o provedor, não dá
 *       pra separar a cota do dia da do minuto.</li>
 * </ul>
 */
@Slf4j
@RequiredArgsConstructor
public class GenericChatErrorTranslator {

    private static final int MAX_CAUSE_DEPTH = 20;

    private final Duration defaultRetryAfter;

    public ChatException translate(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof RestClientResponseException http && http.getStatusCode().value() == 429) {
                return new ChatRateLimitedException(retryAfter(http.getResponseHeaders()), error);
            }
            if ((current instanceof TransientAiException || current instanceof NonTransientAiException)
                    && current.getMessage() != null && current.getMessage().startsWith("429")) {
                return new ChatRateLimitedException(defaultRetryAfter, error);
            }
            current = current.getCause();
        }
        // Erro que ninguém reconheceu: o stack trace ajuda a escrever o
        // tradutor que falta.
        log.error("Falha do provedor do LLM não reconhecida", error);
        return new ChatUnavailableException(error);
    }

    private Duration retryAfter(HttpHeaders headers) {
        String value = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value != null) {
            try {
                return Duration.ofSeconds(Math.max(1, Long.parseLong(value.strip())));
            } catch (NumberFormatException httpDate) {
                // Retry-After também pode ser uma data; aí vale a espera padrão.
            }
        }
        return defaultRetryAfter;
    }
}
