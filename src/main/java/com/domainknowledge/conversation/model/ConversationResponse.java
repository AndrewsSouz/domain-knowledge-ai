package com.domainknowledge.conversation.model;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.Builder;

/**
 * A conversa com todas as mensagens, em ordem (spec 005, RF6). O dono não
 * sai: só ele lê a conversa.
 */
@Builder
public record ConversationResponse(
        UUID id,
        Instant createdAt,
        Instant lastActivityAt,
        int messageCount,
        List<ConversationMessage> messages) {

    public static ConversationResponse from(Conversation conversation) {
        return ConversationResponse.builder()
                .id(conversation.id())
                .createdAt(conversation.createdAt())
                .lastActivityAt(conversation.lastActivityAt())
                .messageCount(conversation.messageCount())
                .messages(conversation.messages() == null ? List.of() : conversation.messages())
                .build();
    }
}
