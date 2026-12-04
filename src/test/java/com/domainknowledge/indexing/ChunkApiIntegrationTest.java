package com.domainknowledge.indexing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.domainknowledge.document.DocumentFixtures;
import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.indexing.model.NewChunk;
import com.domainknowledge.indexing.repository.ChunkRepository;
import com.domainknowledge.infrastructure.ai.integration.FakeEmbeddingIntegration;
import com.domainknowledge.infrastructure.ai.model.EmbeddingPurpose;
import com.domainknowledge.ingestion.model.UploadRequest;
import com.domainknowledge.ingestion.service.DocumentUploadService;
import com.domainknowledge.support.IntegrationTest;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** {@code GET /v1/documents/{id}/chunks} pelo HTTP de verdade (spec 002, A11). */
@IntegrationTest
class ChunkApiIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    DocumentUploadService uploadService;

    @Autowired
    DocumentRepository documents;

    @Autowired
    DocumentLifecycle lifecycle;

    @Autowired
    ChunkRepository chunks;

    private RestClient http;

    @BeforeEach
    void setUp() {
        documents.deleteAllInBatch();
        http = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .defaultStatusHandler(status -> true, (request, response) -> { })
                .build();
    }

    /** A11: documento indexado → trechos na ordem, com texto e página, sem o vetor. */
    @Test
    void indexedDocumentListsItsChunksInOrderWithoutVectors() throws IOException {
        UUID id = upload("fixtures/travel-policy.pdf");
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(documents.findById(id).orElseThrow().getStatus()).isEqualTo(DocumentStatus.INDEXED));

        JsonNode body = get("/v1/documents/{id}/chunks?size=100", id);

        JsonNode content = body.get("content");
        assertThat(content.size()).isGreaterThan(1);
        assertThat(body.get("page").get("totalElements").asInt()).isEqualTo(content.size());
        for (int i = 0; i < content.size(); i++) {
            JsonNode chunk = content.get(i);
            assertThat(chunk.get("index").asInt()).isEqualTo(i);
            assertThat(chunk.get("pageStart").asInt()).isPositive();
            assertThat(chunk.propertyNames()).containsExactlyInAnyOrder("index", "content", "pageStart", "pageEnd");
        }
        assertThat(content.get(0).get("content").asString()).startsWith("Política de Viagens Corporativas");
    }

    /** Paginação: a segunda página continua de onde a primeira parou. */
    @Test
    void pagesFollowTheDocumentOrder() throws IOException {
        UUID id = upload("fixtures/travel-policy.pdf");
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(documents.findById(id).orElseThrow().getStatus()).isEqualTo(DocumentStatus.INDEXED));

        JsonNode second = get("/v1/documents/{id}/chunks?page=1&size=2", id);

        assertThat(second.get("content").get(0).get("index").asInt()).isEqualTo(2);
        assertThat(second.get("page").get("number").asInt()).isEqualTo(1);
    }

    /** A11: id inexistente → {@code 404}. */
    @Test
    void unknownDocumentAnswers404() {
        ResponseEntity<String> response = http.get()
                .uri("/v1/documents/{id}/chunks", UUID.randomUUID()).retrieve().toEntity(String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    /**
     * RF9: documento que não está {@code INDEXED} → página vazia, mesmo com
     * trecho gravado (inserido à mão, como se o processamento estivesse no meio).
     */
    @Test
    void documentNotIndexedListsNothing() {
        Document document = lifecycle.register(DocumentFixtures.newDocument());
        lifecycle.claimForProcessing(document.getId());
        FakeEmbeddingIntegration fake = new FakeEmbeddingIntegration(768);
        chunks.insertAll(List.of(NewChunk.builder()
                .documentId(document.getId()).documentVersion(1).index(0).content("rascunho")
                .embedding(fake.embed(List.of("rascunho"), EmbeddingPurpose.DOCUMENT).getFirst())
                .embeddingModel(fake.model())
                .build()), Instant.now());

        JsonNode body = get("/v1/documents/{id}/chunks", document.getId());

        assertThat(body.get("content").size()).isZero();
        assertThat(body.get("page").get("totalElements").asInt()).isZero();
    }

    private JsonNode get(String uri, Object... variables) {
        ResponseEntity<String> response = http.get().uri(uri, variables).retrieve().toEntity(String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return JSON.readTree(response.getBody());
    }

    private UUID upload(String fixture) throws IOException {
        ClassPathResource resource = new ClassPathResource(fixture);
        return uploadService.upload(UploadRequest.builder()
                .originalFilename(resource.getFilename())
                .sizeBytes(resource.contentLength())
                .content(resource)
                .build()).document().getId();
    }
}
