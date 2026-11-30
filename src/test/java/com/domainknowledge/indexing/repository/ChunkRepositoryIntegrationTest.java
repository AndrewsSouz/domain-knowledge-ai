package com.domainknowledge.indexing.repository;

import static com.domainknowledge.document.DocumentFixtures.newDocument;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.indexing.model.Chunk;
import com.domainknowledge.indexing.model.NewChunk;
import com.domainknowledge.indexing.model.SimilarChunk;
import com.domainknowledge.support.IntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

@IntegrationTest
class ChunkRepositoryIntegrationTest {

    private static final int DIMENSIONS = 768;
    private static final String MODEL = "fake";
    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    @Autowired
    ChunkRepository chunks;

    @Autowired
    DocumentRepository documents;

    @Autowired
    DocumentLifecycle lifecycle;

    @BeforeEach
    void cleanTables() {
        // O on delete cascade leva os trechos junto.
        documents.deleteAllInBatch();
    }

    @Test
    void pagesChunksInDocumentOrder() {
        Document document = documentIn(DocumentStatus.INDEXED);
        chunks.insertAll(List.of(chunk(document, 2, axis(2)), chunk(document, 0, axis(0)), chunk(document, 1, axis(1))), NOW);

        Page<Chunk> first = chunks.findByDocument(document.getId(), 1, PageRequest.of(0, 2));
        Page<Chunk> second = chunks.findByDocument(document.getId(), 1, PageRequest.of(1, 2));

        assertThat(first.getTotalElements()).isEqualTo(3);
        assertThat(first.getContent()).extracting(Chunk::index).containsExactly(0, 1);
        assertThat(second.getContent()).extracting(Chunk::index).containsExactly(2);
        assertThat(first.getContent().getFirst()).isEqualTo(Chunk.builder()
                .index(0).content("trecho 0").pageStart(1).pageEnd(2).build());
    }

    @Test
    void keepsNullPagesForDocx() {
        Document document = documentIn(DocumentStatus.INDEXED);
        NewChunk withoutPage = NewChunk.builder()
                .documentId(document.getId()).documentVersion(1).index(0).content("sem página")
                .embedding(axis(0)).embeddingModel(MODEL).build();
        chunks.insertAll(List.of(withoutPage), NOW);

        Chunk read = chunks.findByDocument(document.getId(), 1, PageRequest.of(0, 10)).getContent().getFirst();

        assertThat(read.pageStart()).isNull();
        assertThat(read.pageEnd()).isNull();
    }

    @Test
    void rejectsTheSameIndexTwice() {
        Document document = documentIn(DocumentStatus.INDEXED);
        chunks.insertAll(List.of(chunk(document, 0, axis(0))), NOW);

        assertThatThrownBy(() -> chunks.insertAll(List.of(chunk(document, 0, axis(0))), NOW))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void rejectsVectorOfAnotherDimension() {
        Document document = documentIn(DocumentStatus.INDEXED);
        NewChunk shortVector = chunk(document, 0, new float[] {1, 0, 0});

        assertThatThrownBy(() -> chunks.insertAll(List.of(shortVector), NOW))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("expected 768 dimensions");
    }

    @Test
    void sameChunkAlwaysGetsTheSameId() {
        UUID documentId = UUID.randomUUID();
        NewChunk once = NewChunk.builder().documentId(documentId).documentVersion(1).index(3).build();
        NewChunk again = NewChunk.builder().documentId(documentId).documentVersion(1).index(3).build();
        NewChunk next = NewChunk.builder().documentId(documentId).documentVersion(1).index(4).build();

        assertThat(once.id()).isEqualTo(again.id()).isNotEqualTo(next.id());
    }

    @Test
    void deletesOnlyTheChunksOfThatDocument() {
        Document document = documentIn(DocumentStatus.INDEXED);
        Document other = documentIn(DocumentStatus.INDEXED);
        chunks.insertAll(List.of(chunk(document, 0, axis(0)), chunk(document, 1, axis(1)), chunk(other, 0, axis(0))), NOW);

        assertThat(chunks.deleteByDocument(document.getId(), 1)).isEqualTo(2);

        assertThat(chunks.findByDocument(document.getId(), 1, PageRequest.of(0, 10))).isEmpty();
        assertThat(chunks.findByDocument(other.getId(), 1, PageRequest.of(0, 10))).hasSize(1);
    }

    @Test
    void deletingTheDocumentDeletesItsChunks() {
        Document document = documentIn(DocumentStatus.INDEXED);
        chunks.insertAll(List.of(chunk(document, 0, axis(0))), NOW);

        documents.deleteById(document.getId());
        documents.flush();

        assertThat(chunks.findByDocument(document.getId(), 1, PageRequest.of(0, 10))).isEmpty();
    }

    @Test
    void findsTheMostSimilarChunksFirst() {
        Document document = documentIn(DocumentStatus.INDEXED);
        float[] query = axis(0);
        chunks.insertAll(List.of(
                chunk(document, 0, axis(1)),                // perpendicular: similaridade 0
                chunk(document, 1, query),                  // mesmo vetor: similaridade 1
                chunk(document, 2, mix(0, 1))), NOW);       // 45 graus: similaridade ~0,707

        List<SimilarChunk> found = chunks.findSimilar(query, MODEL, 2);

        assertThat(found).extracting(SimilarChunk::chunkIndex).containsExactly(1, 2);
        assertThat(found.get(0).score()).isCloseTo(1.0, within(1e-6));
        assertThat(found.get(1).score()).isCloseTo(Math.sqrt(0.5), within(1e-6));
        assertThat(found.get(0).documentTitle()).isEqualTo(document.getTitle());
        assertThat(found.get(0).documentId()).isEqualTo(document.getId());
        assertThat(found.get(0).pageStart()).isEqualTo(1);
    }

    @Test
    void searchIgnoresDocumentsThatAreNotIndexed() {
        Document processing = documentIn(DocumentStatus.PROCESSING);
        Document indexed = documentIn(DocumentStatus.INDEXED);
        chunks.insertAll(List.of(chunk(processing, 0, axis(0)), chunk(indexed, 0, axis(1))), NOW);

        List<SimilarChunk> found = chunks.findSimilar(axis(0), MODEL, 10);

        assertThat(found).extracting(SimilarChunk::documentId).containsExactly(indexed.getId());
    }

    @Test
    void searchIgnoresVectorsOfAnotherModel() {
        Document document = documentIn(DocumentStatus.INDEXED);
        NewChunk otherModel = NewChunk.builder()
                .documentId(document.getId()).documentVersion(1).index(0).content("outro modelo")
                .embedding(axis(0)).embeddingModel("another-model").build();
        chunks.insertAll(List.of(otherModel), NOW);

        assertThat(chunks.findSimilar(axis(0), MODEL, 10)).isEmpty();
    }

    @Test
    void writesTheVectorInPgvectorTextFormat() {
        assertThat(ChunkRepository.toVectorLiteral(new float[] {0.5f, -1f, 1.0E-5f})).isEqualTo("[0.5,-1.0,1.0E-5]");
    }

    /** Documento gravado em {@code PROCESSING} ou {@code INDEXED}. */
    private Document documentIn(DocumentStatus status) {
        Document document = documents.saveAndFlush(Document.received(newDocument(), NOW));
        lifecycle.claimForProcessing(document.getId());
        if (status == DocumentStatus.INDEXED) {
            lifecycle.markIndexed(document.getId());
        }
        return documents.findById(document.getId()).orElseThrow();
    }

    private static NewChunk chunk(Document document, int index, float[] embedding) {
        return NewChunk.builder()
                .documentId(document.getId())
                .documentVersion(document.getVersion())
                .index(index)
                .content("trecho " + index)
                .pageStart(1)
                .pageEnd(2)
                .embedding(embedding)
                .embeddingModel(MODEL)
                .build();
    }

    /** Vetor unitário num eixo: dois eixos diferentes são perpendiculares. */
    private static float[] axis(int position) {
        float[] vector = new float[DIMENSIONS];
        vector[position] = 1;
        return vector;
    }

    /** Vetor unitário a 45 graus entre dois eixos. */
    private static float[] mix(int a, int b) {
        float[] vector = new float[DIMENSIONS];
        vector[a] = (float) Math.sqrt(0.5);
        vector[b] = (float) Math.sqrt(0.5);
        return vector;
    }
}
