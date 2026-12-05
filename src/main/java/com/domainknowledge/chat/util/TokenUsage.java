package com.domainknowledge.chat.util;

import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;

/** Os tokens de uma chamada ao LLM, como vão pro log da resposta e da reescrita. */
public final class TokenUsage {

    private TokenUsage() {
    }

    /** {@code tokens: 812 de entrada e 95 de saída}; {@code tokens: ?} se o provedor não informou. */
    public static String describe(ChatResponse response) {
        Usage usage = response == null ? null : response.getMetadata().getUsage();
        if (usage == null) {
            return "tokens: ?";
        }
        return "tokens: %s de entrada e %s de saída".formatted(usage.getPromptTokens(), usage.getCompletionTokens());
    }
}
