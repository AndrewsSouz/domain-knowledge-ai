package com.domainknowledge.support;

import com.domainknowledge.infrastructure.ai.config.EmbeddingProperties;
import com.domainknowledge.infrastructure.ai.integration.ScriptedEmbeddingIntegration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Provedor de embedding dos testes de integração: o dublê roteirizado no lugar
 * do fake. Sem roteiro, ele responde igual ao fake; um teste que precisa de
 * {@code 429} ou de cota esgotada (spec 002, A7 e A10) manda as falhas antes.
 *
 * <p>Fica em todos os testes de integração, não só nos que roteirizam: um bean
 * diferente numa classe só criaria outro contexto Spring, com outros
 * containers.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestEmbeddingConfiguration {

    @Bean
    @Primary
    ScriptedEmbeddingIntegration scriptedEmbeddingIntegration(EmbeddingProperties properties) {
        return new ScriptedEmbeddingIntegration(properties.dimensions());
    }
}
