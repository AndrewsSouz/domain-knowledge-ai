package com.domainknowledge.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 004, A1: sem a identidade do gateway, {@code 401} em todo {@code /v1}
 * (ADR 0011); o Actuator continua aberto pra infraestrutura.
 */
@IntegrationTest
class GatewaySecurityIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Test
    void everyApiEndpointWithoutTheIdentityIs401() {
        RestClient anonymous = ApiClient.anonymous(port);
        UUID id = UUID.randomUUID();

        assertUnauthorized(anonymous.get().uri("/v1/documents").retrieve().toEntity(String.class));
        assertUnauthorized(anonymous.get().uri("/v1/documents/{id}", id).retrieve().toEntity(String.class));
        assertUnauthorized(anonymous.get().uri("/v1/documents/{id}/chunks", id).retrieve().toEntity(String.class));
        assertUnauthorized(anonymous.post().uri("/v1/documents").contentType(MediaType.MULTIPART_FORM_DATA)
                .body(upload()).retrieve().toEntity(String.class));
        assertUnauthorized(anonymous.post().uri("/v1/search").contentType(MediaType.APPLICATION_JSON)
                .body("{\"query\": \"trample\"}").retrieve().toEntity(String.class));
        assertUnauthorized(anonymous.post().uri("/v1/questions").contentType(MediaType.APPLICATION_JSON)
                .body("{\"question\": \"trample\"}").retrieve().toEntity(String.class));
    }

    @Test
    void blankOrTooLongIdentityIs401() {
        assertUnauthorized(ApiClient.as(port, " ").get().uri("/v1/documents").retrieve().toEntity(String.class));
        assertUnauthorized(ApiClient.as(port, "a".repeat(101)).get().uri("/v1/documents")
                .retrieve().toEntity(String.class));
    }

    @Test
    void identityWithUpTo100CharactersPasses() {
        ResponseEntity<String> response = ApiClient.as(port, "a".repeat(100)).get().uri("/v1/documents")
                .retrieve().toEntity(String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void actuatorHealthNeedsNoIdentity() {
        ResponseEntity<String> response = ApiClient.anonymous(port).get().uri("/actuator/health")
                .retrieve().toEntity(String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    /**
     * Com a identidade do gateway, a requisição conta como autenticada também
     * no Actuator; mesmo assim o health não mostra os detalhes da
     * infraestrutura (bucket, cluster do Kafka), só o status de cada parte.
     */
    @Test
    void healthHidesTheDetailsEvenForAnIdentifiedRequest() {
        JsonNode health = JSON.readTree(ApiClient.forPort(port).get().uri("/actuator/health")
                .retrieve().body(String.class));

        for (String component : new String[] {"db", "kafka", "storage", "mongo"}) {
            assertThat(health.get("components").get(component).has("details")).as(component).isFalse();
        }
    }

    /** O {@code /error} aberto: um erro numa requisição identificada mantém o status dele. */
    @Test
    void errorsOfAnIdentifiedRequestKeepTheirStatus() {
        RestClient http = ApiClient.forPort(port);

        ResponseEntity<String> notFound = http.get().uri("/v1/documents/{id}", UUID.randomUUID())
                .retrieve().toEntity(String.class);
        ResponseEntity<String> badRequest = http.get().uri("/v1/documents?status=DESCONHECIDO")
                .retrieve().toEntity(String.class);

        assertThat(notFound.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(badRequest.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private static void assertUnauthorized(ResponseEntity<String> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        JsonNode problem = JSON.readTree(response.getBody());
        assertThat(problem.get("title").asString()).isEqualTo("Requisição sem identificação");
        assertThat(problem.get("status").asInt()).isEqualTo(401);
        assertThat(problem.get("detail").asString()).contains("X-User-Id");
    }

    private static MultiValueMap<String, Object> upload() {
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource("%PDF-1.4".getBytes()) {
            @Override
            public String getFilename() {
                return "sample.pdf";
            }
        });
        return form;
    }
}
