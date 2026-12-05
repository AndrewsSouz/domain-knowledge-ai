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
import org.springframework.ai.chat.prompt.Prompt;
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
 * A reescrita da pergunta de continuação, de ponta a ponta (spec 005, RF3 e
 * RF5). O LLM roteirizado devolve a reescrita que o teste escolher; com o
 * embedding fake, a reescrita igual ao texto de um trecho acha esse trecho,
 * o que prova que a busca usou a reescrita, e não a pergunta.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ConversationRewriteIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BONUS = "O bônus de fim de ano é de dois salários.";
    private static final String MID_YEAR = "Quem entrou no meio do ano recebe o bônus proporcional.";
    private static final String FOLLOW_UP = "e pra quem entrou em julho?";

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
    private Document midYear;

    @BeforeEach
    void setUp() {
        mongo.remove(new Query(), Conversation.class);
        documents.deleteAllInBatch();
        llm.reset();
        ana = ApiClient.as(port, "ana", "rh");
        ChunkFixtures.documentWithChunk(lifecycle, chunks,
                DocumentFixtures.ownedBy("carla", "rh"), BONUS, DocumentStatus.INDEXED);
        midYear = ChunkFixtures.documentWithChunk(lifecycle, chunks,
                DocumentFixtures.ownedBy("carla", "rh"), MID_YEAR, DocumentStatus.INDEXED);
    }

    /**
     * A1 e A3: a segunda pergunta é reescrita com o histórico, a busca usa a
     * reescrita (acha o trecho de texto igual a ela), e a reescrita aparece
     * na resposta e na conversa; a primeira pergunta não tem reescrita.
     */
    @Test
    void followUpIsRewrittenAndTheSearchUsesTheRewrite() {
        String id = create();
        ask(id, BONUS);
        llm.answerNext(MID_YEAR);

        JsonNode result = ask(id, FOLLOW_UP);

        assertThat(result.get("rewrittenQuestion").asString()).isEqualTo(MID_YEAR);
        assertThat(result.get("sources").get(0).get("documentId").asString()).isEqualTo(midYear.getId().toString());

        assertThat(llm.prompts()).hasSize(3);
        Prompt rewrite = llm.prompts().get(1);
        assertThat(rewrite.getSystemMessage().getText()).contains("rewrite the last question");
        assertThat(rewrite.getUserMessage().getText())
                .contains("User: " + BONUS)
                .contains("Assistant: Resposta do LLM fake")
                .endsWith("Last question:\n" + FOLLOW_UP);
        Prompt answer = llm.prompts().get(2);
        assertThat(answer.getUserMessage().getText())
                .contains("Question:\n" + FOLLOW_UP)
                .contains("[1] Política de férias\n" + MID_YEAR);

        JsonNode messages = read(id).get("messages");
        assertThat(messages).hasSize(4);
        assertThat(messages.get(0).has("rewrittenQuestion") && !messages.get(0).get("rewrittenQuestion").isNull())
                .isFalse();
        assertThat(messages.get(2).get("content").asString()).isEqualTo(FOLLOW_UP);
        assertThat(messages.get(2).get("rewrittenQuestion").asString()).isEqualTo(MID_YEAR);
    }

    /**
     * A5: com 12 mensagens na conversa, a sétima pergunta leva só as 10
     * últimas aos dois prompts (reescrita e resposta); a leitura mostra todas.
     */
    @Test
    void onlyTheLastTenMessagesReachTheLlm() {
        String id = create();
        for (int i = 1; i <= 6; i++) {
            ask(id, "pergunta número " + i);
        }
        assertThat(read(id).get("messages")).hasSize(12);
        int before = llm.prompts().size();
        llm.answerNext(BONUS);

        ask(id, "pergunta número 7");

        assertThat(llm.prompts()).hasSize(before + 2);
        for (Prompt prompt : llm.prompts().subList(before, before + 2)) {
            assertThat(prompt.getUserMessage().getText())
                    .doesNotContain("pergunta número 1\n")
                    .contains("User: pergunta número 2", "User: pergunta número 6");
        }
        assertThat(read(id).get("messages")).hasSize(14);
    }

    /** Decisão 7: reescrita vazia dá 502; nada é gravado e a resposta nem é pedida. */
    @Test
    void unreadableRewriteAnswers502AndStoresNothing() {
        String id = create();
        ask(id, BONUS);
        llm.answerNext("   ");

        ResponseEntity<String> response = post(id, FOLLOW_UP);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(JSON.readTree(response.getBody()).get("title").asString())
                .isEqualTo("Reescrita da pergunta fora do formato");
        assertThat(llm.prompts()).hasSize(2);
        assertThat(read(id).get("messageCount").asInt()).isEqualTo(2);
    }

    /** Decisão 7: o LLM fora na reescrita dá 503, como na resposta; nada é gravado. */
    @Test
    void providerDownOnTheRewriteAnswers503AndStoresNothing() {
        String id = create();
        ask(id, BONUS);
        llm.failNext(new ChatUnavailableException(new RuntimeException("timeout")));

        ResponseEntity<String> response = post(id, FOLLOW_UP);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(read(id).get("messageCount").asInt()).isEqualTo(2);
    }

    /** RF3 e RNF3: a reescrita tem a linha dela no log, com o tamanho e sem o texto. */
    @Test
    void theRewriteLogLineHasTheSizeButNotTheText(CapturedOutput output) {
        String id = create();
        ask(id, BONUS);
        llm.answerNext(MID_YEAR);

        ask(id, FOLLOW_UP);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(output.getOut().lines())
                .anyMatch(line -> line.contains("[ana] [" + id + "]")
                        && line.contains("Pergunta reescrita (caracteres: " + FOLLOW_UP.length() + " → "
                                + MID_YEAR.length() + ", histórico: 2 mensagens")));
        assertThat(output.getOut()).doesNotContain(FOLLOW_UP).doesNotContain(MID_YEAR);
    }

    private String create() {
        return JSON.readTree(ana.post().uri("/v1/conversations").retrieve().body(String.class))
                .get("id").asString();
    }

    private JsonNode ask(String id, String question) {
        ResponseEntity<String> response = post(id, question);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return JSON.readTree(response.getBody());
    }

    private ResponseEntity<String> post(String id, String question) {
        return ana.post().uri("/v1/conversations/{id}/questions", id)
                .contentType(MediaType.APPLICATION_JSON)
                .body(JSON.writeValueAsString(Map.of("question", question)))
                .retrieve().toEntity(String.class);
    }

    private JsonNode read(String id) {
        return JSON.readTree(ana.get().uri("/v1/conversations/{id}", id).retrieve().body(String.class));
    }
}
