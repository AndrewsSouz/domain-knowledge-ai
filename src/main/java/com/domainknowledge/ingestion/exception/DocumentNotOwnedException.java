package com.domainknowledge.ingestion.exception;

import java.util.UUID;

/**
 * Reprocesso pedido por quem lê o documento, mas não o enviou (spec 006, RF6,
 * {@code 403}). Documento sem dono (os de antes da 0.4.0) também cai aqui:
 * ninguém reprocessa pela API.
 */
public class DocumentNotOwnedException extends RuntimeException {

    public DocumentNotOwnedException(UUID documentId) {
        super("Só quem enviou o documento pode reprocessá-lo (documento " + documentId + ")");
    }
}
