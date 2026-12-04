package com.domainknowledge.infrastructure.ai.config;

import com.domainknowledge.infrastructure.ai.integration.EmbeddingIntegration;
import com.domainknowledge.infrastructure.ai.integration.FakeEmbeddingIntegration;
import com.domainknowledge.infrastructure.ai.integration.GeminiEmbeddingIntegration;
import java.net.http.HttpClient;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Escolhe o provedor de embedding pela chave (ADR 0006): com
 * {@code GEMINI_API_KEY}, o Gemini; sem ela, o fake, com aviso no log
 * (spec 002, RNF2).
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
class EmbeddingConfiguration {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    /**
     * Um lote de 20 trechos responde em ~1 s (T001). Uma chamada travada não
     * pode segurar o consumidor do Kafka até ele ser dado como morto.
     */
    static final Duration READ_TIMEOUT = Duration.ofSeconds(60);

    @Bean
    EmbeddingIntegration embeddingIntegration(EmbeddingProperties embedding, GeminiProperties gemini) {
        if (!gemini.hasApiKey()) {
            log.warn("Sem GEMINI_API_KEY: embeddings gerados pelo fake, sem sentido semântico. "
                    + "A busca só acha texto idêntico; serve pra teste e desenvolvimento.");
            return new FakeEmbeddingIntegration(embedding.dimensions());
        }
        log.info("Embeddings pelo Gemini: modelo {}, {} dimensões", gemini.embeddingModel(), embedding.dimensions());
        return new GeminiEmbeddingIntegration(restClientBuilder(), gemini, embedding);
    }

    private static RestClient.Builder restClientBuilder() {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(READ_TIMEOUT);
        return RestClient.builder().requestFactory(requestFactory);
    }
}
