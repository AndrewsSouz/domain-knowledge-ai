package com.domainknowledge.indexing.service;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.indexing.exception.ChecksumMismatchException;
import com.domainknowledge.indexing.model.Chunk;
import com.domainknowledge.indexing.model.NewChunk;
import com.domainknowledge.indexing.model.TextSection;
import com.domainknowledge.infrastructure.ai.model.EmbeddingPurpose;
import com.domainknowledge.infrastructure.ai.service.EmbeddingService;
import com.domainknowledge.infrastructure.storage.service.ObjectStorage;
import com.domainknowledge.ingestion.model.DocumentType;
import com.domainknowledge.shared.util.ContentHasher;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * O trabalho de indexar um documento (spec 002; plan 002 §8): baixa o
 * original, confere o SHA-256, extrai o texto, divide em trechos e gera o
 * embedding de cada um. Não grava nada: quem grava, junto com o
 * {@code INDEXED}, é o {@link ChunkWriter}.
 *
 * <p>Todos os vetores são gerados antes de gravar qualquer coisa (tudo ou
 * nada por documento, spec 002 §7, decisão 4): se a aplicação cair no meio,
 * nada fica pela metade no banco, e o reprocessamento começa do zero. Por
 * isso pode ser repetido sem efeito duplicado: o Kafka entrega "pelo menos
 * uma vez", e um documento em {@code PROCESSING} é processado de novo depois
 * de uma queda (spec 001, RF6).
 */
@Slf4j
@Component
@RequiredArgsConstructor
class DocumentIndexer {

    private final ObjectStorage storage;
    private final TextExtractor extractor;
    private final TextChunker chunker;
    private final EmbeddingService embeddings;
    private final ObservationRegistry observations;

    /**
     * @return os trechos do documento, na ordem, cada um com o vetor
     * @throws RuntimeException se não deu pra indexar; o error handler do
     *         Kafka decide se tenta de novo
     */
    public List<NewChunk> index(Document document) {
        byte[] content = download(document);
        DocumentType type = DocumentType.fromMediaType(document.getContentType())
                .orElseThrow(() -> new IllegalStateException(
                        "Tipo de documento não suportado na indexação: " + document.getContentType()));

        List<TextSection> sections = Observation.createNotStarted("dka.indexing.extract", observations)
                .contextualName("extract text")
                .lowCardinalityKeyValue("type", type.name())
                .observe(() -> extractor.extract(content, type));
        List<Chunk> chunks = chunker.split(sections);
        if (type == DocumentType.PDF) {
            log.info("Texto extraído do PDF (páginas: {}, trechos: {})", sections.size(), chunks.size());
        } else {
            log.info("Texto extraído do {} (trechos: {})", type, chunks.size());
        }

        List<float[]> vectors = embeddings.embed(chunks.stream().map(Chunk::content).toList(),
                EmbeddingPurpose.DOCUMENT);
        String model = embeddings.model();
        List<NewChunk> result = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            Chunk chunk = chunks.get(i);
            result.add(NewChunk.builder()
                    .documentId(document.getId())
                    .documentVersion(document.getVersion())
                    .index(chunk.index())
                    .content(chunk.content())
                    .pageStart(chunk.pageStart())
                    .pageEnd(chunk.pageEnd())
                    .embedding(vectors.get(i))
                    .embeddingModel(model)
                    .build());
        }
        return result;
    }

    /**
     * O original inteiro em memória (até 20 MB, o limite do upload): o hash e a
     * extração leem o mesmo conteúdo, sem baixar duas vezes.
     */
    private byte[] download(Document document) {
        byte[] content;
        try (InputStream in = storage.get(document.getStorageKey())) {
            content = in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String actual;
        try (InputStream in = new ByteArrayInputStream(content)) {
            actual = ContentHasher.sha256(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (!actual.equals(document.getSha256())) {
            throw new ChecksumMismatchException(document.getSha256(), actual);
        }
        return content;
    }
}
