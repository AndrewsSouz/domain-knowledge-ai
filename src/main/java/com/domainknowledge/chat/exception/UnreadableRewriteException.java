package com.domainknowledge.chat.exception;

/**
 * O LLM devolveu a reescrita da pergunta vazia, ou mais longa que o limite da
 * busca (spec 005, decisão 7): {@code 502}, como a resposta fora do formato.
 */
public class UnreadableRewriteException extends RuntimeException {

    public UnreadableRewriteException(String message) {
        super(message);
    }
}
