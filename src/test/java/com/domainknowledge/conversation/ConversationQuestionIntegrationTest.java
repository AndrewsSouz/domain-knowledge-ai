package com.domainknowledge.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.domainknowledge.conversation.model.Conversation;
import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.indexing.repository.ChunkRepository;
import com.domainknowledge.infrastructure.ai.exception.ChatUnavailableException;
import com.domainknowledge.infrastructure.ai.integration.FakeChatModel;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.ChunkFixtures;
import com.domainknowledge.support.DocumentFixtures;
import com.domainknowledge.support.IntegrationTest;
import com.domainknowledge.support.ScriptedChatModel;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A pergunta numa conversa, de ponta a ponta (spec 005): HTTP, MongoDB, a
 * busca com o filtro de permissão e o LLM roteirizado guardando os prompts.
 * Com o embedding fake, só texto idêntico fica perto: a pergunta igual ao
 * texto de um trecho acha esse trecho.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ConversationQuestionIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BONUS = "O bônus de fim de ano é de dois salários.";
    private static final String MID_YEAR = "Quem entrou no meio do ano recebe o bônus proporcional.";

    @LocalServerPort
    int port;

    @Autowired
    MongoTemplate mongo;

    @Autowired
    DocumentRepository documents;

    @Autowired
    DocumentLifecycle lifecycle;

    @Autowired
    ChunkRepository chunks;

    @Autowired
    ScriptedChatModel llm;

    private RestClient ana;
    private Document readable;

    @BeforeEach
    void setUp() {
        mongo.remove(new Query(), Conversation.class);
        documents.deleteAllInBatch();
        llm.reset();
        ana = ApiClient.as(port, "ana", "rh");
        readable = ChunkFixtures.documentWithChunk(lifecycle, chunks,
                DocumentFixtures.ownedBy("carla", "rh"), BONUS, DocumentStatus.INDEXED);
    }

    /**
     * A2: a primeira pergunta chama o LLM uma vez só e busca pela pergunta
     * como veio; o par fica gravado com as fontes.
     */
    @Test
    void firstQuestionIsAnsweredAndStored() {
        String id = create(ana);

        JsonNode result = ask(ana, id, BONUS);

        assertThat(result.get("answered").asBoolean()).isTrue();
        assertThat(result.get("answer").asString()).isEqualTo(FakeChatModel.ANSWER);
        assertThat(result.get("sources").get(0).get("documentId").asString()).isEqualTo(readable.getId().toString());
        assertThat(result.get("rewrittenQuestion").isNull()).isTrue();
        assertThat(llm.prompts()).hasSize(1);
        assertThat(llm.prompts().getFirst().getUserMessage().getText()).startsWith("Question:");

        JsonNode conversation = read(ana, id);
        assertThat(conversation.get("messageCount").asInt()).isEqualTo(2);
        JsonNode messages = conversation.get("messages");
        assertThat(messages.get(0).get("role").asString()).isEqualTo("QUESTION");
        assertThat(messages.get(0).get("content").asString()).isEqualTo(BONUS);
        assertThat(messages.get(1).get("role").asString()).isEqualTo("ANSWER");
        assertThat(messages.get(1).get("answered").asBoolean()).isTrue();
        assertThat(messages.get(1).get("sources").get(0).get("content").asString()).isEqualTo(BONUS);
    }

    /** A4: a segunda pergunta leva a primeira e a resposta dela no prompt da resposta. */
    @Test
    void theAnswerPromptCarriesTheConversationSoFar() {
        ChunkFixtures.documentWithChunk(lifecycle, chunks,
                DocumentFixtures.ownedBy("carla", "rh"), MID_YEAR, DocumentStatus.INDEXED);
        String id = create(ana);
        ask(ana, id, BONUS);

        ask(ana, id, MID_YEAR);

        // Resposta, reescrita (o fake devolve a pergunta como veio) e resposta.
        assertThat(llm.prompts()).hasSize(3);
        String user = llm.prompts().getLast().getUserMessage().getText();
        assertThat(user).startsWith("Conversation so far (oldest first):")
                .contains("User: " + BONUS)
                .contains("Assistant: Resposta do LLM fake, sem provedor configurado: o trecho é o mais parecido")
                .contains("Question:\n" + MID_YEAR);
        assertThat(user.indexOf("User: " + BONUS)).isLessThan(user.indexOf("Question:"));
        assertThat(read(ana, id).get("messageCount").asInt()).isEqualTo(4);
    }

    /** O "não encontrei" também é gravado: a próxima pergunta pode se referir a ele. */
    @Test
    void notFoundIsStoredToo() {
        String id = create(ana);

        JsonNode result = ask(ana, id, "qual a receita de bolo de cenoura?");

        assertThat(result.get("answered").asBoolean()).isFalse();
        assertThat(llm.prompts()).isEmpty();
        JsonNode answer = read(ana, id).get("messages").get(1);
        assertThat(answer.get("answered").asBoolean()).isFalse();
        assertThat(answer.get("sources").size()).isZero();
    }

    /** A7 (spec 004, A4): na conversa, trecho de documento que a pessoa não lê não chega ao prompt. */
    @Test
    void chunksTheCallerDoesNotReadNeverReachTheConversation() {
        ChunkFixtures.documentWithChunk(lifecycle, chunks,
                DocumentFixtures.ownedBy("carla", "diretoria"), BONUS, DocumentStatus.INDEXED);
        String id = create(ana);

        JsonNode result = ask(ana, id, BONUS);

        assertThat(result.get("sources").size()).isEqualTo(1);
        assertThat(result.get("sources").get(0).get("documentId").asString()).isEqualTo(readable.getId().toString());
        assertThat(llm.prompts().getFirst().getUserMessage().getText()).contains("[1]").doesNotContain("[2]");
    }

    /** A6: perguntar na conversa de outra pessoa dá 404, sem chamar o LLM nem gravar. */
    @Test
    void askingInSomeoneElsesConversationAnswers404() {
        String id = create(ana);

        ResponseEntity<String> response = post(ApiClient.as(port, "bia", "rh"), id, BONUS);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(llm.prompts()).isEmpty();
        assertThat(read(ana, id).get("messageCount").asInt()).isZero();
    }

    /** Spec 005, decisão 7: o LLM fora dá 503, e nada é gravado; a pessoa pergunta de novo. */
    @Test
    void failedAnswerStoresNothing() {
        String id = create(ana);
        llm.failNext(new ChatUnavailableException(new RuntimeException("timeout")));

        ResponseEntity<String> response = post(ana, id, BONUS);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(llm.prompts()).hasSize(1);
        assertThat(read(ana, id).get("messageCount").asInt()).isZero();
    }

    /** A9: a linha da pergunta sai com a pessoa e a conversa. */
    @Test
    void theQuestionLogLineCarriesTheConversationId(CapturedOutput output) {
        String id = create(ana);

        ask(ana, id, BONUS);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(output.getOut().lines())
                .anyMatch(line -> line.contains("[ana] [" + id + "]") && line.contains("Pergunta respondida")));
    }

    private static String create(RestClient client) {
        return JSON.readTree(client.post().uri("/v1/conversations").retrieve().body(String.class))
                .get("id").asString();
    }

    private static JsonNode ask(RestClient client, String id, String question) {
        ResponseEntity<String> response = post(client, id, question);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return JSON.readTree(response.getBody());
    }

    private static ResponseEntity<String> post(RestClient client, String id, String question) {
        return client.post().uri("/v1/conversations/{id}/questions", id)
                .contentType(MediaType.APPLICATION_JSON)
                .body(JSON.writeValueAsString(Map.of("question", question)))
                .retrieve().toEntity(String.class);
    }

    private static JsonNode read(RestClient client, String id) {
        return JSON.readTree(client.get().uri("/v1/conversations/{id}", id).retrieve().body(String.class));
    }
}
