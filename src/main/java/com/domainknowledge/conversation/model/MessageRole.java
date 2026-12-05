package com.domainknowledge.conversation.model;

/** Quem escreveu a mensagem da conversa (spec 005). */
public enum MessageRole {

    /** A pergunta da pessoa. */
    QUESTION,

    /** A resposta da aplicação, montada pelo LLM com os trechos. */
    ANSWER
}
