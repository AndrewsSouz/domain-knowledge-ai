package com.domainknowledge.infrastructure.ai.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.infrastructure.ai.integration.EmbeddingIntegration;
import com.domainknowledge.infrastructure.ai.integration.FakeEmbeddingIntegration;
import com.domainknowledge.infrastructure.ai.integration.GeminiEmbeddingIntegration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Escolha do provedor pela chave (ADR 0006; spec 002, RNF2). */
class EmbeddingConfigurationTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(Properties.class, EmbeddingConfiguration.class)
            .withPropertyValues(
                    "ai.embedding.dimensions=768",
                    "ai.embedding.batch-size=20",
                    "ai.embedding.requests-per-minute=90",
                    "ai.embedding.tokens-per-minute=27000",
                    "ai.embedding.max-rate-limit-retries=5",
                    "ai.gemini.base-url=https://generativelanguage.googleapis.com/v1beta",
                    "ai.gemini.embedding-model=gemini-embedding-2");

    @Test
    void withoutKeyUsesTheFake() {
        context.withPropertyValues("ai.gemini.api-key=").run(app ->
                assertThat(app.getBean(EmbeddingIntegration.class)).isInstanceOf(FakeEmbeddingIntegration.class));
    }

    @Test
    void withKeyUsesGemini() {
        context.withPropertyValues("ai.gemini.api-key=some-key").run(app -> {
            assertThat(app.getBean(EmbeddingIntegration.class)).isInstanceOf(GeminiEmbeddingIntegration.class);
            assertThat(app.getBean(EmbeddingIntegration.class).model()).isEqualTo("gemini-embedding-2");
        });
    }

    @EnableConfigurationProperties({EmbeddingProperties.class, GeminiProperties.class})
    static class Properties {
    }
}
