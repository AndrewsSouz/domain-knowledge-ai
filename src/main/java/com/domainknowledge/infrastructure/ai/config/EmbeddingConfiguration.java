package com.domainknowledge.infrastructure.ai.config;

import com.domainknowledge.infrastructure.ai.integration.EmbeddingIntegration;
import com.domainknowledge.infrastructure.ai.integration.FakeEmbeddingIntegration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Escolhe o provedor de embedding pela chave (ADR 0006): sem
 * {@code GEMINI_API_KEY}, o fake, com aviso no log (spec 002, RNF2).
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
class EmbeddingConfiguration {

    @Bean
    EmbeddingIntegration embeddingIntegration(EmbeddingProperties embedding, GeminiProperties gemini) {
        if (!gemini.hasApiKey()) {
            log.warn("Sem GEMINI_API_KEY: embeddings gerados pelo fake, sem sentido semântico. "
                    + "A busca só acha texto idêntico; serve pra teste e desenvolvimento.");
        }
        return new FakeEmbeddingIntegration(embedding.dimensions());
    }
}
