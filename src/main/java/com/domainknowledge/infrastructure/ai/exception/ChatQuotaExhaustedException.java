package com.domainknowledge.infrastructure.ai.exception;

/** Acabou a cota do dia do provedor do LLM: esperar minutos não resolve. */
public class ChatQuotaExhaustedException extends ChatException {

    public ChatQuotaExhaustedException(Throwable cause) {
        super("A cota diária do provedor do LLM acabou; tente de novo amanhã", cause);
    }
}
