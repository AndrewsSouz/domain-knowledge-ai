package com.domainknowledge.indexing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.indexing.exception.NoExtractableTextException;
import com.domainknowledge.indexing.model.Chunk;
import com.domainknowledge.indexing.model.SimilarChunk;
import com.domainknowledge.indexing.repository.ChunkRepository;
import com.domainknowledge.indexing.service.TextChunker;
import com.domainknowledge.indexing.service.TextExtractor;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingQuotaExhaustedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingRateLimitedException;
import com.domainknowledge.infrastructure.ai.integration.FakeEmbeddingIntegration;
import com.domainknowledge.infrastructure.ai.model.EmbeddingPurpose;
import com.domainknowledge.ingestion.model.DocumentType;
import com.domainknowledge.infrastructure.kafka.service.Outbox;
import com.domainknowledge.ingestion.model.DocumentUploadedEvent;
import com.domainknowledge.ingestion.model.UploadRequest;
import com.domainknowledge.ingestion.service.DocumentUploadService;
import com.domainknowledge.support.IngestionFixtures;
import com.domainknowledge.support.IntegrationTest;
import com.domainknowledge.support.ScriptedEmbeddingIntegration;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Indexação de verdade, do upload aos trechos com vetor no banco (spec 002,
 * A1 a A5, A7 e A10). O embedding é o dublê roteirizado: sem roteiro, igual
 * ao fake.
 */
@IntegrationTest
class ChunkIndexingIntegrationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    /** Sem as 3 retentativas do error handler (1 s + 2 s + 4 s), a falha chega bem antes. */
    private static final Duration NO_RETRY_TIMEOUT = Duration.ofSeconds(4);
    private static final int DIMENSIONS = 768;

    @Autowired
    DocumentUploadService uploadService;

    @Autowired
    DocumentRepository documents;

    @Autowired
    ChunkRepository chunks;

    @Autowired
    TextExtractor extractor;

    @Autowired
    TextChunker chunker;

    @Autowired
    ScriptedEmbeddingIntegration embedding;

    @Autowired
    Outbox outbox;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @BeforeEach
    void clean() {
        documents.deleteAllInBatch();
        embedding.reset();
    }

    /** A1: PDF → {@code INDEXED}, trechos na ordem, com o texto, a página e o vetor certos. */
    @Test
    void pdfIsIndexedWithPagesAndVectors() throws IOException {
        UUID id = upload("fixtures/travel-policy.pdf");

        awaitStatus(id, DocumentStatus.INDEXED);
        List<Chunk> stored = storedChunks(id);
        assertThat(stored).hasSizeGreaterThan(1)
                .isEqualTo(expectedChunks("fixtures/travel-policy.pdf", DocumentType.PDF));
        assertThat(stored.getFirst().content()).startsWith("Política de Viagens Corporativas");
        assertThat(stored.getFirst().pageStart()).isEqualTo(1);
        assertThat(stored.getLast().pageEnd()).isEqualTo(4);
        assertThat(stored).allSatisfy(chunk -> assertThat(chunk.pageStart()).isNotNull());
        assertVectors(id, stored);
    }

    /** A2: o mesmo com o DOCX, sem página. */
    @Test
    void docxIsIndexedWithoutPages() throws IOException {
        UUID id = upload("fixtures/travel-policy.docx");

        awaitStatus(id, DocumentStatus.INDEXED);
        List<Chunk> stored = storedChunks(id);
        assertThat(stored).hasSizeGreaterThan(1)
                .isEqualTo(expectedChunks("fixtures/travel-policy.docx", DocumentType.DOCX));
        assertThat(stored).allSatisfy(chunk -> {
            assertThat(chunk.pageStart()).isNull();
            assertThat(chunk.pageEnd()).isNull();
        });
        assertVectors(id, stored);
    }

    /** A3: PDF sem texto → {@code FAILED} com a mensagem, sem retentativa. */
    @Test
    void pdfWithoutTextFailsWithoutRetrying() throws IOException {
        UUID id = upload("fixtures/blank.pdf");

        awaitStatus(id, DocumentStatus.FAILED, NO_RETRY_TIMEOUT);
        assertThat(errorMessage(id)).isEqualTo(new NoExtractableTextException().getMessage());
        assertThat(storedChunks(id)).isEmpty();
    }

    /** A4: ZIP com nome {@code .docx} passa no upload e falha na extração, sem retentativa. */
    @Test
    void zipNamedDocxFailsWithoutRetrying() throws IOException {
        UUID id = upload("fixtures/not-a-docx.docx");

        awaitStatus(id, DocumentStatus.FAILED, NO_RETRY_TIMEOUT);
        assertThat(errorMessage(id)).startsWith("Não foi possível ler o DOCX");
    }

    /** RF2: PDF protegido por senha → {@code FAILED}, sem retentativa. */
    @Test
    void passwordProtectedPdfFailsWithoutRetrying() throws IOException {
        UUID id = upload("fixtures/protected.pdf");

        awaitStatus(id, DocumentStatus.FAILED, NO_RETRY_TIMEOUT);
        assertThat(errorMessage(id)).isEqualTo("O documento é protegido por senha");
    }

    /**
     * A5: o evento volta com o documento em {@code PROCESSING} (aplicação caiu
     * depois de gravar, antes de confirmar o offset) → mesmos trechos, mesmos
     * ids, sem duplicata.
     */
    @Test
    void reprocessingDoesNotDuplicateChunks() throws IOException {
        UUID id = upload("fixtures/travel-policy.pdf");
        awaitStatus(id, DocumentStatus.INDEXED);
        List<UUID> before = chunkIds(id);
        int callsBefore = embedding.calls().size();

        jdbcTemplate.update("update document set status = 'PROCESSING' where id = ?", id);
        Document document = documents.findById(id).orElseThrow();
        // O mesmo evento de novo, pelo outbox, como uma reentrega.
        transaction.executeWithoutResult(status -> outbox.append(
                DocumentUploadedEvent.TOPIC, id.toString(), DocumentUploadedEvent.of(document, Instant.now())));

        await().atMost(TIMEOUT).untilAsserted(() -> {
            assertThat(embedding.calls()).hasSizeGreaterThan(callsBefore);
            assertThat(status(id)).isEqualTo(DocumentStatus.INDEXED);
        });
        assertThat(chunkIds(id)).isEqualTo(before);
    }

    /** A7: o provedor responde {@code 429} duas vezes e depois responde → {@code INDEXED}. */
    @Test
    void rateLimitedTwiceThenIndexed() throws IOException {
        embedding.failNext(
                new EmbeddingRateLimitedException("limite por minuto", Duration.ofMillis(10)),
                new EmbeddingRateLimitedException("limite por minuto", Duration.ofMillis(10)));

        UUID id = upload("fixtures/travel-policy.pdf");

        awaitStatus(id, DocumentStatus.INDEXED);
        // A política cabe num lote só: o mesmo lote três vezes.
        assertThat(embedding.calls()).hasSize(3);
        assertThat(embedding.calls()).containsOnly(embedding.calls().getFirst());
        assertThat(storedChunks(id)).isNotEmpty();
    }

    /** A10: cota do dia esgotada → {@code FAILED} com a mensagem de cota, numa chamada só. */
    @Test
    void dailyQuotaExhaustedFailsWithoutRetrying() throws IOException {
        embedding.failNext(new EmbeddingQuotaExhaustedException());

        UUID id = upload("fixtures/travel-policy.pdf");

        awaitStatus(id, DocumentStatus.FAILED, NO_RETRY_TIMEOUT);
        assertThat(errorMessage(id)).isEqualTo(new EmbeddingQuotaExhaustedException().getMessage());
        // Nem o EmbeddingService nem o error handler tentam de novo.
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(3)).untilAsserted(() ->
                assertThat(embedding.calls()).hasSize(1));
        assertThat(storedChunks(id)).isEmpty();
    }

    /**
     * Cada trecho tem um vetor de 768 posições, gerado pelo fake a partir do
     * próprio texto: a busca pelo vetor do texto de um trecho acha esse trecho
     * com similaridade 1 (vetor e texto não trocaram de lugar no caminho).
     */
    private void assertVectors(UUID id, List<Chunk> stored) {
        List<Integer> dimensions = jdbcTemplate.queryForList(
                "select vector_dims(embedding) from chunk where document_id = ?", Integer.class, id);
        assertThat(dimensions).hasSize(stored.size()).containsOnly(DIMENSIONS);
        List<String> models = jdbcTemplate.queryForList(
                "select distinct embedding_model from chunk where document_id = ?", String.class, id);
        assertThat(models).containsExactly(FakeEmbeddingIntegration.MODEL_NAME);

        FakeEmbeddingIntegration fake = new FakeEmbeddingIntegration(DIMENSIONS);
        for (Chunk chunk : stored) {
            float[] vector = fake.embed(List.of(chunk.content()), EmbeddingPurpose.QUERY).getFirst();
            SimilarChunk best = chunks.findSimilar(vector, FakeEmbeddingIntegration.MODEL_NAME, IngestionFixtures.TEST_CALLER, 1).getFirst();
            assertThat(best.chunkIndex()).isEqualTo(chunk.index());
            assertThat(best.score()).isCloseTo(1.0, within(1e-4));
        }
    }

    private List<Chunk> expectedChunks(String fixture, DocumentType type) throws IOException {
        byte[] content = new ClassPathResource(fixture).getContentAsByteArray();
        return chunker.split(extractor.extract(content, type));
    }

    private UUID upload(String fixture) throws IOException {
        ClassPathResource resource = new ClassPathResource(fixture);
        return uploadService.upload(UploadRequest.builder().caller(IngestionFixtures.TEST_CALLER)
                .originalFilename(resource.getFilename())
                .sizeBytes(resource.contentLength())
                .content(resource)
                .build()).document().getId();
    }

    private List<Chunk> storedChunks(UUID id) {
        return chunks.findByDocument(id, 1, PageRequest.of(0, 100)).getContent();
    }

    private List<UUID> chunkIds(UUID id) {
        return jdbcTemplate.queryForList("select id from chunk where document_id = ? order by chunk_index",
                UUID.class, id);
    }

    private DocumentStatus status(UUID id) {
        return documents.findById(id).orElseThrow().getStatus();
    }

    private String errorMessage(UUID id) {
        return documents.findById(id).orElseThrow().getErrorMessage();
    }

    private void awaitStatus(UUID id, DocumentStatus expected) {
        awaitStatus(id, expected, TIMEOUT);
    }

    private void awaitStatus(UUID id, DocumentStatus expected, Duration timeout) {
        await().atMost(timeout).untilAsserted(() -> assertThat(status(id)).isEqualTo(expected));
    }
}
