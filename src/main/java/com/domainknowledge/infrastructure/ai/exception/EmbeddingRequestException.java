package com.domainknowledge.infrastructure.ai.exception;

/**
 * O provedor recusou o pedido por um motivo que repetir não resolve: chave
 * inválida, pedido malformado, resposta que não bate com o pedido.
 */
public class EmbeddingRequestException extends EmbeddingException {

    public EmbeddingRequestException(String message) {
        super(message);
    }

    public EmbeddingRequestException(String message, Throwable cause) {
        super(message, cause);
    }
}
