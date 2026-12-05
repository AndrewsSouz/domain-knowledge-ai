package com.domainknowledge.conversation.model;

import java.time.Instant;
import java.util.UUID;
import lombok.Builder;

/**
 * A conversa sem as mensagens: a resposta da criação e cada item da
 * listagem (spec 005, RF1 e RF6).
 *
 * @param lastActivityAt a hora da última pergunta (ou da criação)
 */
@Builder
public record ConversationSummary(UUID id, Instant createdAt, Instant lastActivityAt, int messageCount) {

    public static ConversationSummary from(Conversation conversation) {
        return ConversationSummary.builder()
                .id(conversation.id())
                .createdAt(conversation.createdAt())
                .lastActivityAt(conversation.lastActivityAt())
                .messageCount(conversation.messageCount())
                .build();
    }
}
