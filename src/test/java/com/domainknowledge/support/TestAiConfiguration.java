package com.domainknowledge.support;

import com.domainknowledge.infrastructure.ai.config.EmbeddingProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Provedores de IA dos testes de integração: os dublês roteirizados no lugar
 * dos fakes. Sem roteiro, respondem igual aos fakes; um teste que precisa de
 * {@code 429}, cota esgotada ou uma resposta específica do LLM manda antes.
 *
 * <p>Ficam em todos os testes de integração, não só nos que roteirizam: um
 * bean diferente numa classe só criaria outro contexto Spring, com outros
 * containers.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestAiConfiguration {

    @Bean
    @Primary
    ScriptedEmbeddingIntegration scriptedEmbeddingIntegration(EmbeddingProperties properties) {
        return new ScriptedEmbeddingIntegration(properties.dimensions());
    }

    /** O {@code ChatClient} da aplicação é montado sobre este, com o advisor de erro de verdade. */
    @Bean
    @Primary
    ScriptedChatModel scriptedChatModel() {
        return new ScriptedChatModel();
    }
}
