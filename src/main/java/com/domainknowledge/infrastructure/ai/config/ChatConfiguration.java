package com.domainknowledge.infrastructure.ai.config;

import com.domainknowledge.infrastructure.ai.integration.ChatErrorTranslator;
import com.domainknowledge.infrastructure.ai.integration.FakeChatModel;
import com.domainknowledge.infrastructure.ai.integration.GenericChatErrorTranslator;
import com.domainknowledge.infrastructure.ai.integration.ProviderErrorAdvisor;
import com.domainknowledge.shared.util.Sleeper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * O LLM da aplicação (ADR 0009). Quem escolhe o provedor é a propriedade
 * {@code spring.ai.model.chat} do Spring AI ({@code AI_CHAT_PROVIDER}): com
 * {@code google-genai}, {@code openai}..., o autoconfig do starter daquele
 * provedor cria o {@link ChatModel}; com {@code none}, nenhum cria, e entra
 * o fake (spec 003, RF8).
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
class ChatConfiguration {

    static final String CHAT_PROVIDER = "spring.ai.model.chat";

    @Bean
    @ConditionalOnProperty(name = CHAT_PROVIDER, havingValue = "none")
    ChatModel fakeChatModel() {
        log.warn("Sem AI_CHAT_PROVIDER: respostas geradas pelo LLM fake, que só cita o primeiro trecho. "
                + "Serve pra teste e desenvolvimento.");
        return new FakeChatModel();
    }

    /** Reserva de tradução de erro, pra provedor sem tradutor próprio (plan §7.1). */
    @Bean
    GenericChatErrorTranslator genericChatErrorTranslator(ChatProperties properties) {
        return new GenericChatErrorTranslator(properties.defaultRetryAfter());
    }

    @Bean
    ProviderErrorAdvisor providerErrorAdvisor(ObjectProvider<ChatErrorTranslator> translators,
            GenericChatErrorTranslator fallback, Sleeper sleeper, ChatProperties properties) {
        return new ProviderErrorAdvisor(
                translators.orderedStream().toList(), fallback, sleeper, properties.maxRateLimitWait());
    }

    /**
     * O {@code ChatClient} que a regra de negócio usa: o do provedor ativo,
     * com o advisor de erro em toda chamada.
     */
    @Bean
    ChatClient chatClient(ChatClient.Builder builder, ProviderErrorAdvisor providerErrorAdvisor) {
        return builder.defaultAdvisors(providerErrorAdvisor).build();
    }
}
