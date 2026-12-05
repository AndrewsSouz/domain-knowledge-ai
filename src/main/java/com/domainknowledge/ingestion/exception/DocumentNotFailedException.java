package com.domainknowledge.ingestion.exception;

import com.domainknowledge.document.model.DocumentStatus;

/** Reprocesso de documento que não está {@code FAILED} (spec 006, RF6, {@code 409}). */
public class DocumentNotFailedException extends RuntimeException {

    public DocumentNotFailedException(DocumentStatus status) {
        super("O documento está %s; só documento FAILED é reprocessado".formatted(status));
    }
}
