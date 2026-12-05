package com.domainknowledge.conversation.exception;

import java.util.UUID;

/**
 * Conversa que não existe, ou que é de outra pessoa ({@code 404}, spec 005,
 * RF7): a resposta é a mesma nos dois casos, pra não confirmar que a
 * conversa existe.
 */
public class ConversationNotFoundException extends RuntimeException {

    public ConversationNotFoundException(UUID id) {
        super("Conversa não encontrada: " + id);
    }
}
