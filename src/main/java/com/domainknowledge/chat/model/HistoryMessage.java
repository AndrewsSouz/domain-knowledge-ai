package com.domainknowledge.chat.model;

import lombok.Builder;

/**
 * Uma mensagem anterior da conversa, como o LLM a vê (spec 005, RF4): quem
 * escreveu e o texto. O {@code chat} não sabe que a conversa existe; quem a
 * guarda passa as últimas mensagens assim.
 */
@Builder
public record HistoryMessage(Role role, String content) {

    public enum Role {

        /** A pergunta da pessoa. */
        USER,

        /** A resposta dada antes. */
        ASSISTANT
    }
}
