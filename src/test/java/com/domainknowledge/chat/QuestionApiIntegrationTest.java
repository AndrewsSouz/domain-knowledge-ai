package com.domainknowledge.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

import com.domainknowledge.chat.model.QuestionResult;
import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.indexing.model.Chunk;
import com.domainknowledge.indexing.repository.ChunkRepository;
import com.domainknowledge.indexing.service.ChunkQueryService;
import com.domainknowledge.infrastructure.ai.integration.FakeChatModel;
import com.domainknowledge.ingestion.model.UploadRequest;
import com.domainknowledge.ingestion.service.DocumentUploadService;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.ChunkFixtures;
import com.domainknowledge.support.DocumentFixtures;
import com.domainknowledge.support.IngestionFixtures;
import com.domainknowledge.support.IntegrationTest;
import com.domainknowledge.support.ScriptedChatModel;
import java.io.IOException;
import java.time.Duration;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.prompt.Prompt;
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
 * A pergunta de ponta a ponta (spec 003, A1 a A3): upload, indexação,
 * {@code POST /v1/questions}, o {@code ChatClient} da aplicação com o advisor
 * de erro, e o LLM roteirizado guardando o prompt que recebeu. Com o
 * embedding fake, só texto idêntico fica perto (score ~1); o resto fica perto
 * de 0, abaixo do limiar.
 */
@IntegrationTest
class QuestionApiIntegrationTest {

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

    @Autowired
    ScriptedChatModel llm;

    private RestClient http;

    @BeforeEach
    void setUp() {
        documents.deleteAllInBatch();
        llm.reset();
        http = ApiClient.forPort(port);
    }

    /**
     * A1 e A3: a pergunta com o texto exato de um trecho → resposta citando
     * esse trecho. O prompt tem as instruções, a pergunta e o trecho numerado
     * com título e página; o trecho idêntico de um documento ainda em
     * {@code PROCESSING} não entra.
     */
    @Test
    void answersCitingTheExcerptThatMatches() throws IOException {
        UUID indexed = indexed("fixtures/travel-policy.pdf");
        Chunk target = chunkQueries.findByDocument(indexed, IngestionFixtures.TEST_CALLER, 0, 100).getContent().stream()
                .min(Comparator.comparingInt(chunk -> chunk.content().length()))
                .orElseThrow();
        assertThat(target.content()).hasSizeLessThanOrEqualTo(2000);
        UUID processing = processingDocumentWithChunk(target.content());

        ResponseEntity<String> response = ask(Map.of("question", target.content()));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = JSON.readTree(response.getBody());
        assertThat(body.get("answered").asBoolean()).isTrue();
        assertThat(body.get("answer").asString()).isEqualTo(FakeChatModel.ANSWER);
        JsonNode sources = body.get("sources");
        assertThat(sources.size()).isEqualTo(1);
        JsonNode source = sources.get(0);
        assertThat(source.get("number").asInt()).isEqualTo(1);
        assertThat(source.get("documentId").asString()).isEqualTo(indexed.toString());
        assertThat(source.get("documentTitle").asString()).isEqualTo("travel-policy.pdf");
        assertThat(source.get("chunkIndex").asInt()).isEqualTo(target.index());
        assertThat(source.get("pageStart").asInt()).isEqualTo(target.pageStart());
        assertThat(source.get("content").asString()).isEqualTo(target.content());
        assertThat(source.get("score").asDouble()).isCloseTo(1.0, within(1e-4));
        assertThat(source.get("documentId").asString()).isNotEqualTo(processing.toString());

        assertThat(llm.prompts()).hasSize(1);
        Prompt prompt = llm.prompts().getFirst();
        assertThat(prompt.getSystemMessage().getText()).contains("only with information from the excerpts");
        String user = prompt.getUserMessage().getText();
        assertThat(user).contains(target.content())
                .contains("[1] travel-policy.pdf (page")
                .doesNotContain("[2]");
    }

    /** A2: pergunta sem trecho acima do limiar → sem resposta, e o LLM não é chamado. */
    @Test
    void withoutRelevantExcerptsTheLlmIsNotCalled() throws IOException {
        indexed("fixtures/travel-policy.pdf");

        ResponseEntity<String> response = ask(Map.of("question", "qual a receita de bolo de cenoura?"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = JSON.readTree(response.getBody());
        assertThat(body.get("answered").asBoolean()).isFalse();
        assertThat(body.get("answer").asString()).isEqualTo(QuestionResult.NOT_FOUND);
        assertThat(body.get("sources").size()).isZero();
        assertThat(llm.prompts()).isEmpty();
    }

    /**
     * Spec 004, A4: dois documentos com o mesmo trecho, idêntico à pergunta.
     * O da diretoria, que a Ana não lê, não chega ao prompt do LLM nem às
     * fontes. Quem não lê nenhum recebe "não encontrei", sem chamar o LLM.
     */
    @Test
    void chunksOfDocumentsTheCallerDoesNotReadNeverReachTheLlm() {
        String content = "O bônus de fim de ano é de dois salários.";
        Document readable = ChunkFixtures.documentWithChunk(lifecycle, chunks,
                DocumentFixtures.ownedBy("carla", "rh"), content, DocumentStatus.INDEXED);
        ChunkFixtures.documentWithChunk(lifecycle, chunks,
                DocumentFixtures.ownedBy("carla", "diretoria"), content, DocumentStatus.INDEXED);

        JsonNode ana = JSON.readTree(ask(ApiClient.as(port, "ana", "rh"), Map.of("question", content)).getBody());

        assertThat(ana.get("answered").asBoolean()).isTrue();
        assertThat(ana.get("sources").size()).isEqualTo(1);
        assertThat(ana.get("sources").get(0).get("documentId").asString()).isEqualTo(readable.getId().toString());
        assertThat(llm.prompts()).hasSize(1);
        assertThat(llm.prompts().getFirst().getUserMessage().getText()).contains("[1]").doesNotContain("[2]");

        JsonNode dani = JSON.readTree(ask(ApiClient.as(port, "dani"), Map.of("question", content)).getBody());

        assertThat(dani.get("answered").asBoolean()).isFalse();
        assertThat(llm.prompts()).hasSize(1);
    }

    /** A4 passando pela aplicação inteira: {@code topK} acima do máximo → 400. */
    @Test
    void topKAboveTheMaximumAnswers400() {
        ResponseEntity<String> response = ask(Map.of("question", "reembolso", "topK", 21));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(JSON.readTree(response.getBody()).get("detail").asString())
                .isEqualTo("O topK deve ficar entre 1 e 20");
    }

    private UUID indexed(String fixture) throws IOException {
        ClassPathResource resource = new ClassPathResource(fixture);
        UUID id = uploadService.upload(UploadRequest.builder().caller(IngestionFixtures.TEST_CALLER)
                .originalFilename(resource.getFilename())
                .sizeBytes(resource.contentLength())
                .content(resource)
                .build()).document().getId();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(documents.findById(id).orElseThrow().getStatus()).isEqualTo(DocumentStatus.INDEXED));
        return id;
    }

    /**
     * Documento ainda processando, com um trecho já gravado (inserido à mão),
     * da pessoa padrão: fica de fora pelo status, não pela permissão.
     */
    private UUID processingDocumentWithChunk(String content) {
        return ChunkFixtures.documentWithChunk(lifecycle, chunks, DocumentFixtures.ownedBy(ApiClient.TEST_USER),
                content, DocumentStatus.PROCESSING).getId();
    }

    private ResponseEntity<String> ask(Map<String, Object> body) {
        return ask(http, body);
    }

    private static ResponseEntity<String> ask(RestClient client, Map<String, Object> body) {
        return client.post().uri("/v1/questions").contentType(MediaType.APPLICATION_JSON)
                .body(JSON.writeValueAsString(body))
                .retrieve().toEntity(String.class);
    }
}
