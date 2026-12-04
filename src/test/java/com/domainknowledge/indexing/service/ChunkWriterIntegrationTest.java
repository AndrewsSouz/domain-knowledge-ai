package com.domainknowledge.indexing.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.domainknowledge.document.DocumentFixtures;
import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.indexing.model.NewChunk;
import com.domainknowledge.infrastructure.ai.integration.FakeEmbeddingIntegration;
import com.domainknowledge.infrastructure.ai.model.EmbeddingPurpose;
import com.domainknowledge.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Trechos e {@code INDEXED} na mesma transação (spec 002, RF5, A5 e A6). */
@IntegrationTest
class ChunkWriterIntegrationTest {

    private static final FakeEmbeddingIntegration FAKE = new FakeEmbeddingIntegration(768);

    @Autowired
    ChunkWriter writer;

    @Autowired
    DocumentLifecycle lifecycle;

    @Autowired
    DocumentRepository documents;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private Document document;

    /** Documento em {@code PROCESSING}, como o consumidor deixa antes de gravar. */
    @BeforeEach
    void processingDocument() {
        document = lifecycle.register(DocumentFixtures.newDocument());
        lifecycle.claimForProcessing(document.getId());
    }

    @Test
    void writesChunksAndMarksIndexed() {
        boolean written = writer.replaceAndMarkIndexed(document, List.of(chunk(0), chunk(1)));

        assertThat(written).isTrue();
        assertThat(status()).isEqualTo(DocumentStatus.INDEXED);
        assertThat(chunkIndexes()).containsExactly(0, 1);
    }

    /** Sobra de outro processamento sai: fica só o que foi gravado agora. */
    @Test
    void replacesChunksOfTheSameVersion() {
        jdbcTemplate.update("""
                insert into chunk (id, document_id, document_version, chunk_index, content,
                                   embedding, embedding_model, created_at)
                values (gen_random_uuid(), ?, 1, 7, 'sobra', cast(? as vector), 'fake', now())
                """, document.getId(), vectorLiteral(chunk(7).embedding()));

        writer.replaceAndMarkIndexed(document, List.of(chunk(0)));

        assertThat(chunkIndexes()).containsExactly(0);
    }

    /**
     * A6: falha no meio da gravação (o segundo trecho tem vetor de outra
     * dimensão, o banco recusa) → nenhum trecho fica, e o documento não vira
     * {@code INDEXED}.
     */
    @Test
    void failureInTheMiddleRollsEverythingBack() {
        NewChunk wrongDimension = NewChunk.builder()
                .documentId(document.getId()).documentVersion(1).index(1).content("errado")
                .embedding(new float[] {1, 0, 0}).embeddingModel("fake")
                .build();

        assertThatThrownBy(() -> writer.replaceAndMarkIndexed(document, List.of(chunk(0), wrongDimension)))
                .isInstanceOf(DataAccessException.class);

        assertThat(status()).isEqualTo(DocumentStatus.PROCESSING);
        assertThat(chunkIndexes()).isEmpty();
    }

    /**
     * A5: outro processamento do mesmo documento terminou antes (ou o documento
     * virou {@code FAILED}): nada é gravado.
     */
    @Test
    void documentNoLongerProcessingWritesNothing() {
        lifecycle.markFailed(document.getId(), "falhou em outro lugar");

        boolean written = writer.replaceAndMarkIndexed(document, List.of(chunk(0)));

        assertThat(written).isFalse();
        assertThat(status()).isEqualTo(DocumentStatus.FAILED);
        assertThat(chunkIndexes()).isEmpty();
    }

    private NewChunk chunk(int index) {
        String content = "trecho " + index;
        return NewChunk.builder()
                .documentId(document.getId())
                .documentVersion(1)
                .index(index)
                .content(content)
                .embedding(FAKE.embed(List.of(content), EmbeddingPurpose.DOCUMENT).getFirst())
                .embeddingModel(FAKE.model())
                .build();
    }

    private DocumentStatus status() {
        return documents.findById(document.getId()).orElseThrow().getStatus();
    }

    private List<Integer> chunkIndexes() {
        return jdbcTemplate.queryForList("select chunk_index from chunk where document_id = ? order by chunk_index",
                Integer.class, document.getId());
    }

    private static String vectorLiteral(float[] vector) {
        StringBuilder text = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            text.append(i > 0 ? "," : "").append(vector[i]);
        }
        return text.append(']').toString();
    }
}
