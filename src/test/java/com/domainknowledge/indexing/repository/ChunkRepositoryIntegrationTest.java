package com.domainknowledge.indexing.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.model.NewDocument;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.indexing.model.Chunk;
import com.domainknowledge.indexing.model.NewChunk;
import com.domainknowledge.indexing.model.SimilarChunk;
import com.domainknowledge.shared.model.Caller;
import com.domainknowledge.support.DocumentFixtures;
import com.domainknowledge.support.IntegrationTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class ChunkRepositoryIntegrationTest {

    private static final int DIMENSIONS = 768;
    private static final String MODEL = "fake";
    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    /** Dona dos documentos dos testes que não são de permissão. */
    private static final Caller OWNER = caller("ana");

    @Autowired
    ChunkRepository chunks;

    @Autowired
    DocumentRepository documents;

    @Autowired
    DocumentLifecycle lifecycle;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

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

        List<SimilarChunk> found = chunks.findSimilar(query, MODEL, OWNER, 2);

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

        List<SimilarChunk> found = chunks.findSimilar(axis(0), MODEL, OWNER, 10);

        assertThat(found).extracting(SimilarChunk::documentId).containsExactly(indexed.getId());
    }

    @Test
    void searchIgnoresVectorsOfAnotherModel() {
        Document document = documentIn(DocumentStatus.INDEXED);
        NewChunk otherModel = NewChunk.builder()
                .documentId(document.getId()).documentVersion(1).index(0).content("outro modelo")
                .embedding(axis(0)).embeddingModel("another-model").build();
        chunks.insertAll(List.of(otherModel), NOW);

        assertThat(chunks.findSimilar(axis(0), MODEL, OWNER, 10)).isEmpty();
    }

    /**
     * Spec 004, RF3 e RF4: o filtro da busca em SQL, com os mesmos casos do
     * {@code DocumentTest} pro {@code Document.isReadableBy}. Os três
     * documentos têm um trecho idêntico à pergunta.
     */
    @Test
    void searchReturnsOnlyChunksTheCallerReads() {
        Document own = documentIn(DocumentStatus.INDEXED, DocumentFixtures.ownedBy("ana"));
        Document finance = documentIn(DocumentStatus.INDEXED, DocumentFixtures.ownedBy("ana", "financeiro", "rh"));
        Document old = documentIn(DocumentStatus.INDEXED, DocumentFixtures.ownedBy(null, "todos"));
        chunks.insertAll(List.of(chunk(own, 0, axis(0)), chunk(finance, 0, axis(0)), chunk(old, 0, axis(0))), NOW);

        assertThat(documentsFound(caller("ana"))).containsExactlyInAnyOrder(own.getId(), finance.getId());
        assertThat(documentsFound(caller("bia"))).isEmpty();
        assertThat(documentsFound(caller("bia", "rh"))).containsExactly(finance.getId());
        assertThat(documentsFound(caller("bia", "juridico", "financeiro"))).containsExactly(finance.getId());
        assertThat(documentsFound(caller("bia", "juridico"))).isEmpty();
        assertThat(documentsFound(caller("bia", "todos"))).containsExactly(old.getId());
    }

    /**
     * Spec 004, A5 (plan §11): o top-k cheio entre os permitidos, usando o
     * índice HNSW. Um documento grande que a Bia não lê, com 200 trechos
     * perto da pergunta, e um pequeno que ela lê, com 3 trechos mais longe que
     * todos os do grande.
     *
     * <p>Com poucos trechos, o Postgres prefere a busca exata: lê os trechos
     * (pela tabela ou por outro índice) e ordena pela distância, e aí o filtro
     * não perde nada. Pra testar o caso difícil, a transação do teste desliga
     * a leitura sequencial e a ordenação: o único caminho que entrega os
     * trechos na ordem da distância passa a ser o índice HNSW. E baixa o
     * {@code hnsw.ef_search} pra 10: o índice entrega só 10 candidatos por
     * rodada, todos do documento grande. O controle, sem a busca iterativa,
     * prova que o cenário exercita o problema: devolve menos de 3.
     */
    @Test
    void searchFillsTheTopKWithAllowedChunksUsingTheHnswIndex() {
        Document big = documentIn(DocumentStatus.INDEXED, DocumentFixtures.ownedBy("carla", "financeiro"));
        Document small = documentIn(DocumentStatus.INDEXED, DocumentFixtures.ownedBy("carla", "rh"));
        List<NewChunk> rows = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            rows.add(chunk(big, i, arc(0.002 * i)));          // de 0 a 0,4 rad da pergunta
        }
        for (int i = 0; i < 3; i++) {
            rows.add(chunk(small, i, arc(0.6 + 0.05 * i)));   // depois de todos os do grande
        }
        chunks.insertAll(rows, NOW);
        // O grafo do HNSW guarda, até o vacuum, os trechos que os outros testes
        // apagaram, e eles mudam o caminho da busca: com ef_search 10 e sem a
        // busca iterativa, o resultado do controle deixaria de ser previsível.
        // Reconstruído, o índice tem só os trechos deste teste.
        jdbc.sql("reindex index idx_chunk_embedding").update();
        Caller bia = caller("bia", "rh");

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.sql("set local enable_seqscan = off").update();
            jdbc.sql("set local enable_sort = off").update();
            jdbc.sql("set local hnsw.ef_search = 10").update();

            List<SimilarChunk> found = chunks.findSimilar(axis(0), MODEL, bia, 3);
            String plan = String.join("\n", similarQuery("explain " + ChunkRepository.FIND_SIMILAR_SQL, bia)
                    .query(String.class).list());
            jdbc.sql("set local hnsw.iterative_scan = off").update();
            List<UUID> control = similarQuery(ChunkRepository.FIND_SIMILAR_SQL, bia)
                    .query((rs, row) -> rs.getObject("document_id", UUID.class)).list();
            String controlPlan = String.join("\n", similarQuery("explain " + ChunkRepository.FIND_SIMILAR_SQL, bia)
                    .query(String.class).list());

            assertThat(found).extracting(SimilarChunk::documentId).containsOnly(small.getId());
            assertThat(found).extracting(SimilarChunk::chunkIndex).containsExactly(0, 1, 2);
            assertThat(plan).contains("Index Scan using idx_chunk_embedding");
            assertThat(controlPlan).contains("Index Scan using idx_chunk_embedding");
            assertThat(control).as(controlPlan.replaceAll("\\[[^]]*]", "[...]")).hasSizeLessThan(3);
        });
    }

    @Test
    void writesTheVectorInPgvectorTextFormat() {
        assertThat(ChunkRepository.toVectorLiteral(new float[] {0.5f, -1f, 1.0E-5f})).isEqualTo("[0.5,-1.0,1.0E-5]");
    }

    /** Documento de {@link #OWNER}, gravado em {@code PROCESSING} ou {@code INDEXED}. */
    private Document documentIn(DocumentStatus status) {
        return documentIn(status, DocumentFixtures.ownedBy(OWNER.id()));
    }

    private Document documentIn(DocumentStatus status, NewDocument data) {
        Document document = documents.saveAndFlush(Document.received(data, NOW));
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

    /** Os documentos dos trechos que a busca devolve pra pessoa. */
    private List<UUID> documentsFound(Caller caller) {
        return chunks.findSimilar(axis(0), MODEL, caller, 10).stream().map(SimilarChunk::documentId).toList();
    }

    /** A consulta da busca, com os parâmetros, rodada direto (pro {@code EXPLAIN} e pro controle). */
    private JdbcClient.StatementSpec similarQuery(String sql, Caller caller) {
        return jdbc.sql(sql)
                .param("query", ChunkRepository.toVectorLiteral(axis(0)))
                .param("model", MODEL)
                .param("callerId", caller.id())
                .param("callerGroups", caller.groups().toArray(String[]::new))
                .param("limit", 3);
    }

    private static Caller caller(String id, String... groups) {
        return Caller.builder().id(id).groups(Set.of(groups)).build();
    }

    /**
     * Vetor unitário no plano dos eixos 0 e 1, a {@code radians} da pergunta
     * ({@code axis(0)}). Todos no mesmo arco deixam o grafo do HNSW ligado:
     * vetores quase perpendiculares a todo o resto ficariam sem caminho de
     * chegada no grafo, e nem a busca iterativa os acharia.
     */
    private static float[] arc(double radians) {
        float[] vector = new float[DIMENSIONS];
        vector[0] = (float) Math.cos(radians);
        vector[1] = (float) Math.sin(radians);
        return vector;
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
