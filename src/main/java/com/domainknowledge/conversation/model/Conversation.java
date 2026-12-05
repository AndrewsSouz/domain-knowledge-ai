package com.domainknowledge.conversation.model;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.Builder;
import org.springframework.data.annotation.Id;

/**
 * Uma conversa (spec 005; ADR 0012): um documento da coleção
 * {@code conversation} no MongoDB, com as mensagens dentro, na ordem em que
 * foram escritas.
 *
 * <p>Sem anotação do MongoDB: o nome da coleção sai do nome da classe, e o
 * {@code @Id} é o do Spring Data, que vale pra qualquer banco. Quem conhece
 * o MongoDB é o repositório.
 *
 * @param ownerId        quem criou: o id que o gateway informa (RF1); só
 *                       essa pessoa lê e pergunta na conversa
 * @param lastActivityAt a hora da última pergunta (ou da criação); a
 *                       expiração conta a partir dela (RF9)
 * @param messageCount   quantas mensagens a conversa tem, pra listagem não
 *                       precisar trazer as mensagens
 * @param messages       vazio quando a consulta não pediu as mensagens
 */
@Builder
public record Conversation(
        @Id UUID id,
        String ownerId,
        Instant createdAt,
        Instant lastActivityAt,
        int messageCount,
        List<ConversationMessage> messages) {
}
