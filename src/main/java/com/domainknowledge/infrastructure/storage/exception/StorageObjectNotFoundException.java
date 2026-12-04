package com.domainknowledge.infrastructure.storage.exception;

/** O objeto não existe no bucket. Não adianta tentar de novo (spec 001, RF7). */
public class StorageObjectNotFoundException extends StorageException {

    public StorageObjectNotFoundException(String key, Throwable cause) {
        super("Objeto não encontrado no storage: " + key, cause);
    }
}
