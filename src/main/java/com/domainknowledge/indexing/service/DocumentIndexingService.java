package com.domainknowledge.indexing.service;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.document.service.DocumentQueryService;
import com.domainknowledge.indexing.model.NewChunk;
import com.domainknowledge.ingestion.model.DocumentUploadedEvent;
import com.domainknowledge.shared.util.DurationFormat;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Leva um documento da fila até {@code INDEXED} (plan 001 §8, plan 002 §8). Não
 * trata erro: qualquer exceção sobe pro error handler do Kafka, que decide
 * entre tentar de novo e marcar {@code FAILED} (plan 001 §7). Assim o
 * {@code FAILED} é decidido num lugar só.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentIndexingService {

    private final DocumentQueryService documents;
    private final DocumentLifecycle lifecycle;
    private final DocumentIndexer indexer;
    private final ChunkWriter chunkWriter;
    private final Clock clock;

    public void index(DocumentUploadedEvent event) {
        Document document = documents.getById(event.documentId());
        if (document.getVersion() != event.version()) {
            // Evento de outra versão do documento. Não acontece enquanto nova versão
            // do mesmo documento estiver no backlog (roadmap).
            log.warn("Evento da versão {} ignorado: o documento está na versão {}",
                    event.version(), document.getVersion());
            return;
        }
        // Só assume se estiver em RECEIVED, QUEUED ou PROCESSING (spec 001, RF6): INDEXED e
        // FAILED ficam como estão; PROCESSING é o caso da aplicação que caiu no meio.
        if (!lifecycle.claimForProcessing(document.getId())) {
            log.info("Evento ignorado: o documento já está {}", document.getStatus());
            return;
        }
        Instant start = clock.instant();
        List<NewChunk> chunks = indexer.index(document);
        if (chunkWriter.replaceAndMarkIndexed(document, chunks)) {
            log.info("Documento indexado (trechos: {}, tempo total: {})", chunks.size(),
                    DurationFormat.format(Duration.between(start, clock.instant())));
        } else {
            log.info("Trechos descartados: o documento saiu de PROCESSING enquanto era indexado");
        }
    }
}
