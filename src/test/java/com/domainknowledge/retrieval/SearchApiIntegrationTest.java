package com.domainknowledge.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.indexing.model.Chunk;
import com.domainknowledge.indexing.repository.ChunkRepository;
import com.domainknowledge.indexing.service.ChunkQueryService;
import com.domainknowledge.ingestion.model.UploadRequest;
import com.domainknowledge.ingestion.service.DocumentUploadService;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.ChunkFixtures;
import com.domainknowledge.support.DocumentFixtures;
import com.domainknowledge.support.IngestionFixtures;
import com.domainknowledge.support.IntegrationTest;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /v1/search} pelo HTTP de verdade (spec 002, A12). Com o
 * embedding fake, só texto idêntico fica perto: a pergunta igual ao texto de
 * um trecho acha esse trecho com score 1. E só entre os documentos que a
 * pessoa lê (spec 004, A4).
 */
@IntegrationTest
class SearchApiIntegrationTest {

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
    ChunkQueryService chunkQueries;

    @Autowired
    ChunkRepository chunks;

    private RestClient http;

    @BeforeEach
    void setUp() {
        documents.deleteAllInBatch();
        http = ApiClient.forPort(port);
    }

    /**
     * A12: a pergunta com o texto exato de um trecho traz esse trecho em
     * primeiro, com score ~1 e o documento de origem. Um documento em
     * {@code PROCESSING} com um trecho de texto idêntico nunca aparece.
     */
    @Test
    void exactTextOfAChunkComesFirstAndOnlyFromIndexedDocuments() throws IOException {
        UUID indexed = upload("fixtures/travel-policy.pdf");
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(documents.findById(indexed).orElseThrow().getStatus()).isEqualTo(DocumentStatus.INDEXED));
        Chunk target = chunkQueries.findByDocument(indexed, IngestionFixtures.TEST_CALLER, 0, 100).getContent().get(2);
        UUID processing = processingDocumentWithChunk(target.content());

        ResponseEntity<String> response = search(Map.of("query", target.content(), "topK", 3));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode results = JSON.readTree(response.getBody()).get("results");
        assertThat(results.size()).isEqualTo(3);
        JsonNode first = results.get(0);
        assertThat(first.get("documentId").asString()).isEqualTo(indexed.toString());
        assertThat(first.get("documentTitle").asString()).isEqualTo("travel-policy.pdf");
        assertThat(first.get("chunkIndex").asInt()).isEqualTo(2);
        assertThat(first.get("content").asString()).isEqualTo(target.content());
        assertThat(first.get("pageStart").asInt()).isEqualTo(target.pageStart());
        assertThat(first.get("score").asDouble()).isCloseTo(1.0, within(1e-4));
        assertThat(results.get(1).get("score").asDouble()).isLessThan(first.get("score").asDouble());
        for (JsonNode result : results) {
            assertThat(result.get("documentId").asString()).isNotEqualTo(processing.toString());
        }
    }

    @Test
    void withoutIndexedDocumentsTheListIsEmpty() {
        ResponseEntity<String> response = search(Map.of("query", "reembolso de hospedagem"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(JSON.readTree(response.getBody()).get("results").size()).isZero();
    }

    /**
     * Spec 004, A4: dois documentos com o mesmo trecho, idêntico à pergunta.
     * A Ana só lê o do RH: o da diretoria não aparece, nem com score 1. Quem
     * não lê nenhum recebe a lista vazia.
     */
    @Test
    void chunksOfDocumentsTheCallerDoesNotReadNeverAppear() {
        String content = "O bônus de fim de ano é de dois salários.";
        Document readable = ChunkFixtures.documentWithChunk(lifecycle, chunks,
                DocumentFixtures.ownedBy("carla", "rh"), content, DocumentStatus.INDEXED);
        ChunkFixtures.documentWithChunk(lifecycle, chunks,
                DocumentFixtures.ownedBy("carla", "diretoria"), content, DocumentStatus.INDEXED);

        ResponseEntity<String> ana = search(ApiClient.as(port, "ana", "rh"), Map.of("query", content));
        ResponseEntity<String> dani = search(ApiClient.as(port, "dani"), Map.of("query", content));

        JsonNode results = JSON.readTree(ana.getBody()).get("results");
        assertThat(results.size()).isEqualTo(1);
        assertThat(results.get(0).get("documentId").asString()).isEqualTo(readable.getId().toString());
        assertThat(JSON.readTree(dani.getBody()).get("results").size()).isZero();
    }

    /** A12: {@code query} vazia → {@code 400}; {@code topK} acima do máximo → {@code 400} com o limite. */
    @Test
    void invalidRequestsAnswer400() {
        assertThat(search(Map.of("query", "")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<String> tooMany = search(Map.of("query", "reembolso", "topK", 21));
        assertThat(tooMany.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(JSON.readTree(tooMany.getBody()).get("detail").asString())
                .isEqualTo("O topK deve ficar entre 1 e 20");
    }

    /**
     * Documento ainda processando, com um trecho já gravado (inserido à mão),
     * da pessoa padrão: fica de fora pelo status, não pela permissão.
     */
    private UUID processingDocumentWithChunk(String content) {
        return ChunkFixtures.documentWithChunk(lifecycle, chunks, DocumentFixtures.ownedBy(ApiClient.TEST_USER),
                content, DocumentStatus.PROCESSING).getId();
    }

    private ResponseEntity<String> search(Map<String, Object> body) {
        return search(http, body);
    }

    private static ResponseEntity<String> search(RestClient client, Map<String, Object> body) {
        return client.post().uri("/v1/search").contentType(MediaType.APPLICATION_JSON)
                .body(JSON.writeValueAsString(body))
                .retrieve().toEntity(String.class);
    }

    private UUID upload(String fixture) throws IOException {
        ClassPathResource resource = new ClassPathResource(fixture);
        return uploadService.upload(UploadRequest.builder().caller(IngestionFixtures.TEST_CALLER)
                .originalFilename(resource.getFilename())
                .sizeBytes(resource.contentLength())
                .content(resource)
                .build()).document().getId();
    }
}
