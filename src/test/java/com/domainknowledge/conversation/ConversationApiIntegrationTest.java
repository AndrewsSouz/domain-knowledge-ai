package com.domainknowledge.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.domainknowledge.conversation.model.Conversation;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.IntegrationTest;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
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

/** As conversas pelo HTTP de verdade (spec 005): criação, leitura, listagem e A6. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ConversationApiIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    MongoTemplate mongo;

    private RestClient ana;
    private RestClient bia;

    @BeforeEach
    void setUp() {
        mongo.remove(new Query(), Conversation.class);
        ana = ApiClient.as(port, "ana", "rh");
        bia = ApiClient.as(port, "bia", "rh");
    }

    @Test
    void createdConversationIsReadThroughItsLocation(CapturedOutput output) {
        ResponseEntity<String> created = ana.post().uri("/v1/conversations").retrieve().toEntity(String.class);

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        URI location = created.getHeaders().getLocation();
        String id = JSON.readTree(created.getBody()).get("id").asString();
        assertThat(location).hasToString("http://localhost:" + port + "/v1/conversations/" + id);

        JsonNode conversation = body(ana.get().uri(location));
        assertThat(conversation.get("id").asString()).isEqualTo(id);
        assertThat(conversation.get("messageCount").asInt()).isZero();
        assertThat(conversation.get("messages").size()).isZero();
        assertThat(conversation.has("ownerId")).isFalse();

        // RNF5: a linha da criação sai com quem pediu e com a conversa.
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(output.getOut().lines())
                .anyMatch(line -> line.contains("[ana] [" + id + "]") && line.contains("Conversa criada")));
    }

    /** A6: a conversa da Ana não existe pra Bia, e cada uma lista só as próprias. */
    @Test
    void eachPersonSeesOnlyTheirOwnConversations() {
        String anas = create(ana);
        String bias = create(bia);

        ResponseEntity<String> foreign = bia.get().uri("/v1/conversations/{id}", anas)
                .retrieve().toEntity(String.class);
        assertThat(foreign.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(foreign.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(JSON.readTree(foreign.getBody()).get("title").asString()).isEqualTo("Conversa não encontrada");

        assertThat(listedIds(ana)).containsExactly(anas);
        assertThat(listedIds(bia)).containsExactly(bias);
    }

    @Test
    void withoutIdentityAnswers401() {
        assertThat(ApiClient.anonymous(port).post().uri("/v1/conversations").retrieve()
                .toBodilessEntity().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private static String create(RestClient client) {
        return JSON.readTree(client.post().uri("/v1/conversations").retrieve().body(String.class))
                .get("id").asString();
    }

    private static List<String> listedIds(RestClient client) {
        List<String> ids = new ArrayList<>();
        body(client.get().uri("/v1/conversations")).get("content").forEach(item -> ids.add(item.get("id").asString()));
        return ids;
    }

    private static JsonNode body(RestClient.RequestHeadersSpec<?> request) {
        ResponseEntity<String> response = request.retrieve().toEntity(String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return JSON.readTree(response.getBody());
    }
}
