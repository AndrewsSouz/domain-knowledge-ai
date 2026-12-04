package com.domainknowledge.infrastructure.ai.config;

import com.domainknowledge.infrastructure.ai.integration.GeminiChatErrorTranslator;
import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import java.time.Duration;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.model.google.genai.autoconfigure.chat.GoogleGenAiConnectionProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/**
 * O que é do Gemini no LLM (plan 003 §6.2 e §7.1). Só existe com o SDK do
 * Google no classpath: trocar o starter por outro provedor tira esta classe
 * de cena sem mexer em nada.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(name = "com.google.genai.Client")
class GeminiChatConfiguration {

    /**
     * Ligado mesmo com outro provedor ativo: só reconhece exceção do SDK do
     * Google, e o resto passa adiante.
     */
    @Bean
    GeminiChatErrorTranslator geminiChatErrorTranslator(ChatProperties properties) {
        return new GeminiChatErrorTranslator(properties.defaultRetryAfter());
    }

    /**
     * O cliente do SDK do Google no lugar do que o autoconfig do Spring AI
     * criaria (ele só cria o dele se não houver outro). O padrão do SDK
     * repete sozinho até 5 vezes, com espera crescente, em {@code 429} e
     * {@code 5xx}: com 20 perguntas por dia, uma pergunta gastaria 5. Aqui ele
     * faz uma tentativa só, e quem decide repetir é o advisor (spec 003, RF7).
     */
    @Bean
    @ConditionalOnProperty(name = ChatConfiguration.CHAT_PROVIDER, havingValue = "google-genai")
    Client geminiClient(GoogleGenAiConnectionProperties connection, ChatProperties chat) {
        if (!StringUtils.hasText(connection.getApiKey())) {
            throw new IllegalStateException("AI_CHAT_PROVIDER=google-genai precisa da GEMINI_API_KEY "
                    + "(spring.ai.google.genai.api-key)");
        }
        log.info("LLM pelo Gemini: uma tentativa por pergunta, timeout de {} s", chat.timeout().toSeconds());
        return client(connection.getApiKey(), chat.timeout(), null);
    }

    /** @param baseUrl endereço da API; nulo é o do Google (outro, só em teste) */
    static Client client(String apiKey, Duration timeout, String baseUrl) {
        HttpOptions.Builder http = HttpOptions.builder()
                .timeout(Math.toIntExact(timeout.toMillis()))
                // Uma tentativa e nenhum status repetível. Só attempts(1) não
                // basta: no SDK 1.65, depois da última tentativa num status
                // repetível (429, 5xx), o laço ainda dorme de 0 a 2 s antes de
                // devolver a resposta (achado no GeminiChatClientTest).
                .retryOptions(HttpRetryOptions.builder().attempts(1).httpStatusCodes(List.of()).build());
        if (baseUrl != null) {
            http.baseUrl(baseUrl);
        }
        return Client.builder().apiKey(apiKey).httpOptions(http.build()).build();
    }
}
