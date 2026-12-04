package com.domainknowledge.document.exception;

/**
 * Já existe um documento com o mesmo SHA-256. Acontece quando duas
 * requisições com o mesmo arquivo passam juntas pela checagem de duplicado e
 * o {@code unique} do banco barra a segunda.
 */
public class DuplicateDocumentException extends RuntimeException {

    public DuplicateDocumentException(String sha256, Throwable cause) {
        super("Já existe documento com o SHA-256 " + sha256, cause);
    }
}
