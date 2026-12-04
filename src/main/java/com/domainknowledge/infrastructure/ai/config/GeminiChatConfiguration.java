package com.domainknowledge.infrastructure.ai.config;

import com.domainknowledge.infrastructure.ai.integration.GeminiChatErrorTranslator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * O que é do Gemini no LLM (plan 003 §6.2 e §7.1). Só existe com o SDK do
 * Google no classpath: trocar o starter por outro provedor tira esta classe
 * de cena sem mexer em nada.
 */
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
}
