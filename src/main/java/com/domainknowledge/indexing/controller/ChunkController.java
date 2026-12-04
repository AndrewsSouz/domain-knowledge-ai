package com.domainknowledge.indexing.controller;

import com.domainknowledge.indexing.model.Chunk;
import com.domainknowledge.indexing.service.ChunkQueryService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Trechos de um documento indexado (spec 002, RF9). Mesmo prefixo do
 * {@code DocumentController}, mas aqui, no dono da tabela de trechos: assim o
 * pacote {@code document} não depende de {@code indexing}.
 */
@RestController
@RequestMapping("/v1/documents")
@RequiredArgsConstructor
class ChunkController {

    private final ChunkQueryService chunks;

    /** Na ordem do documento: índice, texto e páginas; o vetor não sai. */
    @GetMapping("/{id}/chunks")
    PagedModel<Chunk> list(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return new PagedModel<>(chunks.findByDocument(id, page, size));
    }
}
