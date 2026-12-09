package com.domainknowledge.spike.claimcheck;

import com.openai.errors.RateLimitException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.ai.agent.model.ModelCallInterceptor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatModel.ResponseFormat;
import org.springframework.ai.openai.OpenAiChatOptions;

/** O mesmo LLM da aplicação (gpt-oss-120b no Groq), com o schema estrito de cada agente. */
final class GroqModels {

    private static final int MAX_TRIES = 6;
    private static final Duration MAX_WAIT = Duration.ofSeconds(90);

    private GroqModels() {
    }

    static ChatModel of(String apiKey, Class<?> outputType, String reasoningEffort) {
        // O modo estrito recusa "format" em número (o mesmo caso do
        // PortableOutputConverter da aplicação).
        String schema = new BeanOutputConverter<>(outputType).getJsonSchema()
                .replaceAll(",\\s*\"format\"\\s*:\\s*\"int32\"", "");
        return OpenAiChatModel.builder()
                .options(OpenAiChatOptions.builder()
                        .baseUrl("https://api.groq.com/openai/v1")
                        .apiKey(apiKey)
                        .model("openai/gpt-oss-120b")
                        .temperature(0.2)
                        .reasoningEffort(reasoningEffort)
                        .timeout(Duration.ofSeconds(60))
                        .maxRetries(0)
                        .responseFormat(ResponseFormat.builder()
                                .type(ResponseFormat.Type.JSON_SCHEMA).jsonSchema(schema).strict(true).build())
                        .build())
                .build();
    }

    /** Espera o limite por minuto do plano gratuito; espera longa (cota do dia) sobe como erro. */
    static ModelCallInterceptor waitForRateLimit(AtomicInteger calls) {
        return (joinpoint, prompt, context) -> {
            for (int attempt = 1;; attempt++) {
                try {
                    calls.incrementAndGet();
                    return joinpoint.proceed(prompt, context);
                } catch (RateLimitException e) {
                    Duration wait = e.headers().values("retry-after").stream().findFirst()
                            .map(seconds -> Duration.ofMillis((long) (Double.parseDouble(seconds) * 1000) + 500))
                            .orElse(Duration.ofSeconds(20));
                    if (attempt == MAX_TRIES || wait.compareTo(MAX_WAIT) > 0) {
                        throw e;
                    }
                    sleep(wait);
                }
            }
        };
    }

    private static void sleep(Duration wait) {
        try {
            Thread.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
