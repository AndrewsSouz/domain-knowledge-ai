package com.domainknowledge.infrastructure.ai.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import lombok.Builder;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Acesso ao Gemini ({@code ai.gemini.*}, ADR 0007).
 *
 * @param apiKey         chave da API, vinda do {@code .env}; vazia, a aplicação
 *                       usa o embedding fake (ADR 0006)
 * @param baseUrl        endereço da API REST
 * @param embeddingModel modelo de embedding, gravado em cada trecho
 */
@Builder
@Validated
@ConfigurationProperties("ai.gemini")
public record GeminiProperties(
        String apiKey,
        @NotNull URI baseUrl,
        @NotBlank String embeddingModel) {

    /** Sem chave não há provedor real: entra o fake. */
    public boolean hasApiKey() {
        return apiKey != null && !apiKey.isBlank();
    }
}
