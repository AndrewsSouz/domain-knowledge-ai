package com.domainknowledge.indexing.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.domainknowledge.infrastructure.ai.config.EmbeddingProperties;
import com.domainknowledge.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** A dimensão da coluna {@code vector(768)} lida do banco, comparada com a configurada (plan 002 §10). */
@IntegrationTest
class EmbeddingDimensionCheckIntegrationTest {

    @Autowired
    JdbcClient jdbcClient;

    @Autowired
    EmbeddingProperties properties;

    @Test
    void passesWhenTheConfiguredDimensionMatchesTheColumn() {
        // A aplicação de teste já subiu com a checagem; aqui ela roda de novo, explícita.
        assertThatCode(() -> new EmbeddingDimensionCheck(jdbcClient, properties).afterPropertiesSet())
                .doesNotThrowAnyException();
    }

    @Test
    void failsTheStartupWhenTheDimensionDiffers() {
        EmbeddingProperties other = EmbeddingProperties.builder()
                .dimensions(1536)
                .batchSize(properties.batchSize())
                .requestsPerMinute(properties.requestsPerMinute())
                .tokensPerMinute(properties.tokensPerMinute())
                .maxRateLimitRetries(properties.maxRateLimitRetries())
                .build();

        assertThatThrownBy(() -> new EmbeddingDimensionCheck(jdbcClient, other).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("768")
                .hasMessageContaining("1536")
                .hasMessageContaining("migration");
    }
}
