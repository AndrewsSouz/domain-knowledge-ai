package com.domainknowledge.ingestion.exception;

/** Grupos do upload fora dos limites: quantos e o tamanho do nome (spec 004, RF2, {@code 400}). */
public class InvalidGroupsException extends RuntimeException {

    public InvalidGroupsException(String message) {
        super(message);
    }
}
