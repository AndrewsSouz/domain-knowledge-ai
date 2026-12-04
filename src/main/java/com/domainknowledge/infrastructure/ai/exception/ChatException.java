package com.domainknowledge.infrastructure.ai.exception;

/**
 * Falha ao falar com o LLM, já traduzida do erro do provedor (spec 003, RF7;
 * ADR 0009). Quem traduz é o advisor do {@code ChatClient}: a regra de
 * negócio nunca vê exceção de SDK. A mensagem vai pro cliente da API.
 */
public abstract class ChatException extends RuntimeException {

    protected ChatException(String message, Throwable cause) {
        super(message, cause);
    }
}
