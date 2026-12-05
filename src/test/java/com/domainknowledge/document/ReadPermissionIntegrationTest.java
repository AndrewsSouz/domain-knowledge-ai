package com.domainknowledge.document;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.NewDocument;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.indexing.model.NewChunk;
import com.domainknowledge.indexing.repository.ChunkRepository;
import com.domainknowledge.infrastructure.ai.integration.FakeEmbeddingIntegration;
import com.domainknowledge.infrastructure.ai.model.EmbeddingPurpose;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.DocumentFixtures;
import com.domainknowledge.support.IntegrationTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 004, A3: duas pessoas, documentos de grupos diferentes. A listagem, o
 * {@code GET} por id e os trechos de cada uma mostram só o que ela lê; o
 * documento alheio dá {@code 404}, igual a um id que não existe.
 *
 * <p>As pessoas daqui não estão no grupo {@code todos} da identidade padrão
 * dos testes: um teste de permissão não pode passar por ela.
 */
@IntegrationTest
class ReadPermissionIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    DocumentRepository documents;

    @Autowired
    DocumentLifecycle lifecycle;

    @Autowired
    ChunkRepository chunks;

    private RestClient ana;
    private RestClient bia;
    private Document payroll;
    private Document budget;

    @BeforeEach
    void setUp() {
        documents.deleteAllInBatch();
        ana = ApiClient.as(port, "ana", "rh");
        bia = ApiClient.as(port, "bia", "financeiro");
        // A Ana manda a folha pro RH; o orçamento é da Carla, pro financeiro.
        payroll = indexed(DocumentFixtures.ownedBy("ana", "rh"), "folha de pagamento");
        budget = indexed(DocumentFixtures.ownedBy("carla", "financeiro"), "orçamento do ano");
    }

    @Test
    void eachOneListsOnlyWhatTheyRead() {
        assertThat(listedIds(ana)).containsExactly(payroll.getId().toString());
        assertThat(listedIds(bia)).containsExactly(budget.getId().toString());
        assertThat(listedIds(ApiClient.as(port, "dani"))).isEmpty();
    }

    @Test
    void theReadableDocumentAndItsChunksAreReturned() {
        JsonNode document = body(ana.get().uri("/v1/documents/{id}", payroll.getId()));
        assertThat(document.get("uploadedBy").asString()).isEqualTo("ana");

        JsonNode page = body(bia.get().uri("/v1/documents/{id}/chunks", budget.getId()));
        assertThat(page.get("content").get(0).get("content").asString()).isEqualTo("orçamento do ano");
    }

    /** O alheio responde igual a um id que não existe: mesmo status, mesmo título. */
    @Test
    void someoneElsesDocumentAnswersLikeAnUnknownId() {
        for (String uri : List.of("/v1/documents/{id}", "/v1/documents/{id}/chunks")) {
            ResponseEntity<String> foreign = ana.get().uri(uri, budget.getId()).retrieve().toEntity(String.class);
            ResponseEntity<String> unknown = ana.get().uri(uri, UUID.randomUUID()).retrieve().toEntity(String.class);

            assertThat(foreign.getStatusCode()).as(uri).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(JSON.readTree(foreign.getBody()).get("title"))
                    .isEqualTo(JSON.readTree(unknown.getBody()).get("title"));
            assertThat(foreign.getBody()).doesNotContain("orçamento");
        }
    }

    private List<String> listedIds(RestClient client) {
        List<String> ids = new ArrayList<>();
        body(client.get().uri("/v1/documents")).get("content").forEach(item -> ids.add(item.get("id").asString()));
        return ids;
    }

    private static JsonNode body(RestClient.RequestHeadersSpec<?> request) {
        ResponseEntity<String> response = request.retrieve().toEntity(String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return JSON.readTree(response.getBody());
    }

    /** Documento já {@code INDEXED}, com um trecho, sem passar pelo Kafka. */
    private Document indexed(NewDocument data, String content) {
        Document document = lifecycle.register(data);
        lifecycle.claimForProcessing(document.getId());
        FakeEmbeddingIntegration fake = new FakeEmbeddingIntegration(768);
        chunks.insertAll(List.of(NewChunk.builder()
                .documentId(document.getId()).documentVersion(1).index(0).content(content)
                .embedding(fake.embed(List.of(content), EmbeddingPurpose.DOCUMENT).getFirst())
                .embeddingModel(fake.model())
                .build()), Instant.now());
        lifecycle.markIndexed(document.getId());
        return document;
    }
}
