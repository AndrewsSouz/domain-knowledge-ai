package com.domainknowledge.indexing.exception;

/**
 * O arquivo baixado do storage não tem o SHA-256 registrado no upload: foi
 * trocado ou corrompido. Não adianta tentar de novo (spec 001, RF7).
 */
public class ChecksumMismatchException extends RuntimeException {

    public ChecksumMismatchException(String expected, String actual) {
        super("SHA-256 diferente do registrado no upload (esperado %s, encontrado %s)".formatted(expected, actual));
    }
}
