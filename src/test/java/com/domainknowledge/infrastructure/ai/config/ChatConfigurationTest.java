package com.domainknowledge.infrastructure.ai.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.infrastructure.ai.integration.FakeChatModel;
import com.domainknowledge.shared.service.Sleeper;
import com.google.genai.Client;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.model.chat.client.autoconfigure.ChatClientAutoConfiguration;
import org.springframework.ai.model.google.genai.autoconfigure.chat.GoogleGenAiChatAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiChatAutoConfiguration;
import org.springframework.ai.model.tool.autoconfigure.ToolCallingAutoConfiguration;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.retry.autoconfigure.SpringAiRetryAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.retry.RetryTemplate;

/**
 * Escolha do provedor do LLM pela propriedade {@code spring.ai.model.chat}
 * (spec 003, RF8 e A7), com os autoconfigs de verdade do Spring AI e sem rede.
 */
@ExtendWith(OutputCaptureExtension.class)
class ChatConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    GoogleGenAiChatAutoConfiguration.class,
                    OpenAiChatAutoConfiguration.class,
                    ChatClientAutoConfiguration.class,
                    ToolCallingAutoConfiguration.class,
                    SpringAiRetryAutoConfiguration.class))
            .withUserConfiguration(ChatConfiguration.class, GeminiChatConfiguration.class, OpenAiChatConfiguration.class)
            .withBean(ChatProperties.class, () -> ChatProperties.builder()
                    .timeout(Duration.ofSeconds(30))
                    .maxRateLimitWait(Duration.ofSeconds(5))
                    .defaultRetryAfter(Duration.ofSeconds(60))
                    .build())
            .withBean(Sleeper.class, () -> duration -> { })
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
            .withPropertyValues("spring.ai.retry.max-attempts=0");

    @Test
    void withoutProviderTheFakeAnswersAndWarns(CapturedOutput output) {
        runner.withPropertyValues("spring.ai.model.chat=none").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(ChatModel.class)).isInstanceOf(FakeChatModel.class);
            assertThat(context).hasSingleBean(ChatClient.class);
            assertThat(output).contains("Sem AI_CHAT_PROVIDER");
            // O retry do Spring AI aceita zero repetições (plan §1, item 4).
            assertThat(context).hasSingleBean(RetryTemplate.class);
        });
    }

    @Test
    void geminiWithKeyIsTheProvider() {
        runner.withPropertyValues(
                "spring.ai.model.chat=google-genai",
                "spring.ai.google.genai.api-key=test-key").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(ChatModel.class)).isInstanceOf(GoogleGenAiChatModel.class);
            // O Client é o da aplicação, sem o retry do SDK, e não o do autoconfig.
            assertThat(context.getBeanNamesForType(Client.class)).containsExactly("geminiClient");
        });
    }

    /** Provedor escolhido sem a chave dele não cai no fake calado: não sobe. */
    @Test
    void geminiWithoutKeyDoesNotStart() {
        runner.withPropertyValues(
                "spring.ai.model.chat=google-genai",
                "spring.ai.google.genai.api-key=").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("api-key");
        });
    }

    /** Groq pela API compatível com a da OpenAI: o mesmo ChatClient, outro ChatModel. */
    @Test
    void openAiCompatibleWithKeyIsTheProvider() {
        runner.withPropertyValues(
                "spring.ai.model.chat=openai",
                "spring.ai.openai.api-key=test-key",
                "spring.ai.openai.base-url=https://api.groq.com/openai/v1").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(ChatModel.class)).isInstanceOf(OpenAiChatModel.class);
            assertThat(context).hasSingleBean(ChatClient.class);
        });
    }

    /** O SDK da OpenAI sobe calado sem chave; a checagem não deixa. */
    @Test
    void openAiCompatibleWithoutKeyDoesNotStart() {
        runner.withPropertyValues(
                "spring.ai.model.chat=openai",
                "spring.ai.openai.api-key=").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("GROQ_API_KEY");
        });
    }
}
