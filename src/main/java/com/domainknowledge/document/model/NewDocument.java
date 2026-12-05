package com.domainknowledge.document.model;

import java.util.List;
import java.util.UUID;
import lombok.Builder;

/**
 * Dados de um documento que acabou de chegar, antes de existir no banco.
 *
 * @param id               gerado pela aplicação, porque a chave no storage já
 *                         usa o id antes do insert
 * @param sha256           hash do conteúdo em hexadecimal (64 caracteres)
 * @param storageKey       onde o original foi gravado no storage
 * @param uploadedBy       quem enviou ({@code X-User-Id}, ADR 0011)
 * @param groups           grupos que podem ler, já normalizados; vazio (ou
 *                         nulo), só o dono lê
 */
@Builder
public record NewDocument(
        UUID id,
        String title,
        String originalFilename,
        String contentType,
        long sizeBytes,
        String sha256,
        String storageKey,
        String uploadedBy,
        List<String> groups) {

    public NewDocument {
        groups = groups == null ? List.of() : List.copyOf(groups);
    }
}
