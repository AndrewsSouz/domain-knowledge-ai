package com.domainknowledge.indexing.service;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.indexing.model.NewChunk;
import com.domainknowledge.indexing.repository.ChunkRepository;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Grava os trechos e marca o documento {@code INDEXED} numa transação só
 * (spec 002, RF5; ADR 0003; plan 002 §8): a busca nunca vê meio documento, e
 * um erro no meio desfaz tudo.
 */
@Component
@RequiredArgsConstructor
class ChunkWriter {

    private final DocumentLifecycle lifecycle;
    private final ChunkRepository repository;
    private final Clock clock;

    /**
     * Ordem importa: o {@code markIndexed} vem primeiro porque o {@code UPDATE}
     * trava a linha do documento até o commit. Dois processamentos em paralelo
     * do mesmo documento (rebalanceamento do Kafka): o segundo espera o lock,
     * não acha mais {@code PROCESSING} e sai sem gravar (spec 002, A5).
     *
     * @return {@code false} se o documento não estava mais em {@code PROCESSING}
     *         (outro processamento terminou antes, ou virou {@code FAILED});
     *         nesse caso nada é gravado
     */
    @Transactional
    public boolean replaceAndMarkIndexed(Document document, List<NewChunk> chunks) {
        if (!lifecycle.markIndexed(document.getId())) {
            return false;
        }
        // Não deveria sobrar trecho (um processamento que caiu antes do commit
        // não grava nada), mas apagar antes deixa o passo idempotente por
        // construção.
        repository.deleteByDocument(document.getId(), document.getVersion());
        repository.insertAll(chunks, clock.instant());
        return true;
    }
}
