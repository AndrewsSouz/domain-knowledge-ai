package com.domainknowledge.infrastructure.ai.config;

import com.domainknowledge.infrastructure.ai.translator.OpenAiChatErrorTranslator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

/**
 * O que é da API da OpenAI no LLM (plan 003 §6.5): o starter do Spring AI
 * aponta pro Groq só por propriedade ({@code spring.ai.openai.*}); aqui fica
 * o que não sai por propriedade. Só existe com o SDK da OpenAI no
 * classpath.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(name = "com.openai.client.OpenAIClient")
class OpenAiChatConfiguration {

    /** Ligado mesmo com outro provedor ativo: só reconhece exceção do SDK da OpenAI. */
    @Bean
    OpenAiChatErrorTranslator openAiChatErrorTranslator(ChatProperties properties) {
        return new OpenAiChatErrorTranslator(properties.defaultRetryAfter());
    }

    /**
     * Sem chave, o SDK da OpenAI entra em modo "sem autenticação" e sobe
     * calado; cada pergunta viraria um {@code 401}. Provedor escolhido sem a
     * chave não sobe (spec 003, RF8).
     */
    @Bean
    @ConditionalOnProperty(name = ChatConfiguration.CHAT_PROVIDER, havingValue = "openai")
    InitializingBean openAiApiKeyCheck(Environment environment) {
        return () -> {
            String key = environment.getProperty("spring.ai.openai.chat.api-key",
                    environment.getProperty("spring.ai.openai.api-key", ""));
            if (!StringUtils.hasText(key)) {
                throw new IllegalStateException("AI_CHAT_PROVIDER=openai precisa da chave do provedor "
                        + "(spring.ai.openai.api-key; com o Groq, GROQ_API_KEY)");
            }
            log.info("LLM pela API da OpenAI em {}: modelo {}",
                    environment.getProperty("spring.ai.openai.base-url", "api.openai.com"),
                    environment.getProperty("spring.ai.openai.chat.model", "padrão"));
        };
    }
}
