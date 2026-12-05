package com.domainknowledge.indexing.service;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.service.DocumentQueryService;
import com.domainknowledge.indexing.model.Chunk;
import com.domainknowledge.indexing.model.SimilarChunk;
import com.domainknowledge.indexing.repository.ChunkRepository;
import com.domainknowledge.shared.model.Caller;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Leituras dos trechos para a API e para os outros pacotes (ADR 0002): ninguém
 * fora de {@code indexing} usa o {@code ChunkRepository}.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class ChunkQueryService {

    private final DocumentQueryService documents;
    private final ChunkRepository repository;

    /**
     * Trechos da versão atual do documento, na ordem do documento (spec 002,
     * RF9). Só documento {@code INDEXED} tem trecho visível (RF5): em qualquer
     * outro status, a página vem vazia.
     *
     * @throws com.domainknowledge.document.exception.DocumentNotFoundException
     *         se o id não existe ou a pessoa não lê o documento (spec 004, RF5)
     */
    public Page<Chunk> findByDocument(UUID documentId, Caller caller, int page, int size) {
        Document document = documents.getReadable(documentId, caller);
        PageRequest pageable = PageRequest.of(page, size);
        if (document.getStatus() != DocumentStatus.INDEXED) {
            return Page.empty(pageable);
        }
        return repository.findByDocument(documentId, document.getVersion(), pageable);
    }

    /**
     * Os {@code limit} trechos mais parecidos com o vetor, de documentos
     * {@code INDEXED} e do mesmo modelo de embedding (spec 002, RF10 e RNF3),
     * entre os documentos que a pessoa lê (spec 004, RF4).
     */
    public List<SimilarChunk> findSimilar(float[] vector, String embeddingModel, Caller caller, int limit) {
        return repository.findSimilar(vector, embeddingModel, caller, limit);
    }
}
