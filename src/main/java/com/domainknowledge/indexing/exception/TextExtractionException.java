package com.domainknowledge.indexing.exception;

/**
 * Não deu pra ler o texto do arquivo: corrompido, protegido por senha, ou
 * maior que o limite. Não adianta tentar de novo (spec 002, RF2).
 */
public class TextExtractionException extends RuntimeException {

    public TextExtractionException(String message) {
        super(message);
    }

    public TextExtractionException(String message, Throwable cause) {
        super(message, cause);
    }
}
