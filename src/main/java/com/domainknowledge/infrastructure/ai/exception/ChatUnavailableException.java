package com.domainknowledge.infrastructure.ai.exception;

/**
 * O provedor do LLM não respondeu: fora do ar, erro interno ({@code 5xx}),
 * sem resposta no tempo, ou recusou o pedido por configuração da aplicação (chave
 * inválida, modelo inexistente). Pro cliente da API é tudo indisponibilidade;
 * o motivo de verdade vai pro log.
 */
public class ChatUnavailableException extends ChatException {

    public ChatUnavailableException(Throwable cause) {
        super("O provedor do LLM não está disponível", cause);
    }
}
