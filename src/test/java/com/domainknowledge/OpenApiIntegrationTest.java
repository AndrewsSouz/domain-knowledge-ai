package com.domainknowledge;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Documentação da API: a spec OpenAPI e o Swagger UI abertos, como o
 * {@code /actuator} (o gateway só encaminha {@code /v1/**}, ADR 0011), com os
 * endpoints de {@code /v1} e os cabeçalhos do gateway como esquema de
 * segurança.
 */
@IntegrationTest
class OpenApiIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Test
    void specListsTheV1EndpointsWithoutIdentity() {
        JsonNode spec = apiDocs();

        assertThat(spec.get("paths").propertyNames()).containsExactlyInAnyOrder(
                "/v1/documents", "/v1/documents/{id}", "/v1/documents/{id}/reprocess",
                "/v1/documents/{id}/chunks", "/v1/search", "/v1/questions", "/v1/conversations",
                "/v1/conversations/{id}", "/v1/conversations/{id}/questions");
        assertThat(spec.at("/info/version").asString()).isNotBlank();
    }

    /** Quem chama vem dos cabeçalhos: não é parâmetro de nenhum endpoint. */
    @Test
    void callerIsNotARequestParameter() {
        List<String> parameters = new ArrayList<>();
        apiDocs().get("paths").forEach(path -> path.forEach(operation -> {
            JsonNode declared = operation.path("parameters");
            declared.forEach(parameter -> parameters.add(parameter.get("name").asString()));
        }));

        assertThat(parameters).isNotEmpty().doesNotContain("caller");
    }

    @Test
    void gatewayHeadersAreTheSecurityScheme() {
        JsonNode schemes = apiDocs().at("/components/securitySchemes");

        assertThat(schemes.findValuesAsString("name"))
                .containsExactlyInAnyOrder(ApiClient.USER_HEADER, ApiClient.GROUPS_HEADER);
        assertThat(schemes.findValuesAsString("in")).containsOnly("header");
    }

    @Test
    void tagsInTheOrderOfTheFlow() {
        List<String> tags = new ArrayList<>();
        apiDocs().get("tags").forEach(tag -> tags.add(tag.get("name").asString()));

        assertThat(tags).containsExactly("Documentos", "Busca", "Perguntas", "Conversas");
    }

    @Test
    void swaggerUiOpensWithoutIdentity() {
        var response = anonymous().get().uri("/swagger-ui/index.html").retrieve().toEntity(String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("Swagger UI");
    }

    private JsonNode apiDocs() {
        return JSON.readTree(anonymous().get().uri("/v3/api-docs").retrieve().body(String.class));
    }

    private RestClient anonymous() {
        return ApiClient.anonymous(port);
    }
}
