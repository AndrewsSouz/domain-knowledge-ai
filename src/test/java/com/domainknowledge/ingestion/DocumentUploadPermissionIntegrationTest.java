package com.domainknowledge.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.infrastructure.storage.config.StorageProperties;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Spec 004, A2 e A6: grupos no envio, {@code 403} pra grupo alheio, duplicado por dono. */
@IntegrationTest
class DocumentUploadPermissionIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    DocumentRepository repository;

    @Autowired
    S3Client s3Client;

    @Autowired
    StorageProperties storageProperties;

    @BeforeEach
    void cleanTable() {
        // A fixture tem hash fixo: sem limpar, o envio de um teste viraria
        // duplicado no seguinte.
        repository.deleteAllInBatch();
    }

    /** A2: o dono e os grupos vão pra resposta; repetido e com vírgulas dá o mesmo. */
    @Test
    void uploadWithGroupsTheCallerIsIn() {
        RestClient ana = ApiClient.as(port, "ana", "rh", "financeiro");

        JsonNode repeated = body(upload(ana, "sample.pdf", "RH", "financeiro"));
        JsonNode comma = body(upload(ApiClient.as(port, "bia", "rh", "financeiro"), "sample.pdf", "rh, Financeiro"));

        assertThat(repeated.get("uploadedBy").asString()).isEqualTo("ana");
        assertThat(groups(repeated)).containsExactly("financeiro", "rh");
        assertThat(groups(comma)).containsExactly("financeiro", "rh");
    }

    /** A2: grupo de que a pessoa não participa → 403, e nada no banco nem no storage. */
    @Test
    void groupTheCallerIsNotInIs403AndNothingIsStored() {
        int objectsBefore = storedObjects();

        ResponseEntity<String> response = upload(ApiClient.as(port, "ana", "rh"), "sample.pdf", "rh", "financeiro");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(body(response).get("title").asString()).isEqualTo("Grupo não permitido");
        assertThat(body(response).get("detail").asString()).isEqualTo("Você não participa do grupo financeiro");
        assertThat(repository.count()).isZero();
        assertThat(storedObjects()).isEqualTo(objectsBefore);
    }

    /** A6: o mesmo arquivo é duplicado só pro mesmo dono. */
    @Test
    void sameFileIsADuplicateOnlyForTheSameOwner() {
        ResponseEntity<String> first = upload(ApiClient.as(port, "ana", "rh"), "sample.pdf", "rh");
        ResponseEntity<String> again = upload(ApiClient.as(port, "ana", "rh"), "sample.pdf");
        ResponseEntity<String> other = upload(ApiClient.as(port, "bia", "rh"), "sample.pdf", "rh");

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(id(again)).isEqualTo(id(first));
        // O reenvio não muda os grupos do documento que já existe.
        assertThat(groups(body(again))).containsExactly("rh");
        assertThat(other.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(id(other)).isNotEqualTo(id(first));
        assertThat(repository.count()).isEqualTo(2);
        assertThat(repository.findAll()).extracting("storageKey").doesNotHaveDuplicates();
    }

    private ResponseEntity<String> upload(RestClient http, String fixture, String... groups) {
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ClassPathResource("fixtures/" + fixture));
        for (String group : groups) {
            form.add("groups", group);
        }
        return http.post().uri("/v1/documents").contentType(MediaType.MULTIPART_FORM_DATA).body(form)
                .retrieve().toEntity(String.class);
    }

    private int storedObjects() {
        return s3Client.listObjectsV2Paginator(request -> request.bucket(storageProperties.bucket()))
                .contents().stream().toList().size();
    }

    private static JsonNode body(ResponseEntity<String> response) {
        return JSON.readTree(response.getBody());
    }

    private static String id(ResponseEntity<String> response) {
        return body(response).get("id").asString();
    }

    private static List<String> groups(JsonNode document) {
        return document.get("groups").valueStream().map(JsonNode::asString).toList();
    }
}
