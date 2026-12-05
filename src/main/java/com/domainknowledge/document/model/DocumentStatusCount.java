package com.domainknowledge.document.model;

import lombok.Builder;

/** Quantos documentos há num status (spec 007, RF5). */
@Builder
public record DocumentStatusCount(DocumentStatus status, long count) {
}
