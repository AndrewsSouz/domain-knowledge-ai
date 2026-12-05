package com.domainknowledge.chat.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatResponse;

/** Tokens no log da resposta e da reescrita (spec 003, RNF5; spec 005, RNF3). */
class TokenUsageTest {

    @Test
    void describesInputAndOutputTokens() {
        ChatResponse response = new ChatResponse(List.of(),
                ChatResponseMetadata.builder().usage(new DefaultUsage(812, 95)).build());

        assertThat(TokenUsage.describe(response)).isEqualTo("tokens: 812 de entrada e 95 de saída");
    }

    @Test
    void withoutResponseTheCountIsUnknown() {
        assertThat(TokenUsage.describe(null)).isEqualTo("tokens: ?");
    }
}
