package com.domainknowledge.ingestion.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static com.domainknowledge.support.DocumentFixtures.documentIn;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.infrastructure.storage.exception.StorageException;
import com.domainknowledge.ingestion.exception.EmptyFileException;
import com.domainknowledge.ingestion.exception.EventPublishException;
import com.domainknowledge.ingestion.exception.GroupNotAllowedException;
import com.domainknowledge.ingestion.exception.InvalidGroupsException;
import com.domainknowledge.ingestion.exception.UnsupportedDocumentTypeException;
import com.domainknowledge.ingestion.model.UploadRequest;
import com.domainknowledge.ingestion.model.UploadResult;
import com.domainknowledge.ingestion.service.DocumentUploadService;
import com.domainknowledge.shared.util.GroupNames;
import com.domainknowledge.support.WebMvcGatewayIdentity;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Camada web do upload: status HTTP e Problem Details de cada caso (A4, RF8). */
@WebMvcTest(DocumentUploadController.class)
@Import(WebMvcGatewayIdentity.class)
class DocumentUploadControllerTest {

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    DocumentUploadService uploadService;

    @Test
    void newDocumentAnswers202WithLocation() {
        Document document = documentIn(DocumentStatus.QUEUED);
        when(uploadService.upload(any())).thenReturn(new UploadResult.Accepted(document));

        MvcTestResult result = upload(pdf());

        assertThat(result).hasStatus(HttpStatus.ACCEPTED)
                .hasHeader("Location", "http://localhost/v1/documents/" + document.getId());
        assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(document.getId().toString());
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("QUEUED");
    }

    @Test
    void duplicateAnswers200() {
        Document document = documentIn(DocumentStatus.INDEXED);
        when(uploadService.upload(any())).thenReturn(new UploadResult.AlreadyExists(document));

        assertThat(upload(pdf())).hasStatus(HttpStatus.OK)
                .bodyJson().extractingPath("$.status").isEqualTo("INDEXED");
    }

    @Test
    void emptyFileAnswers400() {
        when(uploadService.upload(any())).thenThrow(new EmptyFileException("vazio.pdf"));

        assertProblem(upload(pdf()), HttpStatus.BAD_REQUEST, "Arquivo vazio");
    }

    @Test
    void unsupportedTypeAnswers415() {
        when(uploadService.upload(any())).thenThrow(new UnsupportedDocumentTypeException("fake.pdf"));

        assertProblem(upload(pdf()), HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Tipo de arquivo não aceito");
    }

    @Test
    void publishFailureAnswers503WithDocumentId() {
        UUID documentId = UUID.randomUUID();
        when(uploadService.upload(any())).thenThrow(new EventPublishException(documentId, new RuntimeException()));

        MvcTestResult result = upload(pdf());

        assertProblem(result, HttpStatus.SERVICE_UNAVAILABLE, "Fila indisponível");
        assertThat(result).bodyJson().extractingPath("$.documentId").isEqualTo(documentId.toString());
    }

    @Test
    void storageFailureAnswers503() {
        when(uploadService.upload(any())).thenThrow(new StorageException("fora do ar", new RuntimeException()));

        assertProblem(upload(pdf()), HttpStatus.SERVICE_UNAVAILABLE, "Storage indisponível");
    }

    @Test
    void unexpectedErrorAnswers500WithoutLeakingDetails() {
        when(uploadService.upload(any())).thenThrow(new IllegalStateException("senha do banco: 123"));

        MvcTestResult result = upload(pdf());

        assertProblem(result, HttpStatus.INTERNAL_SERVER_ERROR, "Erro interno");
        assertThat(result).bodyText().doesNotContain("senha");
    }

    @Test
    void missingFilePartAnswers400() {
        MvcTestResult result = mvc.post().uri("/v1/documents").multipart().param("title", "sem arquivo").exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
    }

    @Test
    void titleLongerThan255Answers400() {
        MvcTestResult result = mvc.post().uri("/v1/documents").multipart()
                .file(pdf()).param("title", "x".repeat(256)).exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
    }

    /**
     * Spec 004, RF2: a pessoa vem dos cabeçalhos do gateway; {@code groups}
     * repetido ou com vírgulas dá os mesmos grupos depois de normalizados.
     */
    @Test
    void callerAndGroupsReachTheService() {
        when(uploadService.upload(any())).thenReturn(new UploadResult.Accepted(documentIn(DocumentStatus.QUEUED)));

        mvc.post().uri("/v1/documents").multipart().file(pdf())
                .header("X-User-Id", "ana").header("X-User-Groups", "RH, financeiro")
                .param("groups", "rh").param("groups", "financeiro").exchange();
        mvc.post().uri("/v1/documents").multipart().file(pdf())
                .header("X-User-Id", "ana").header("X-User-Groups", "RH, financeiro")
                .param("groups", "rh,financeiro").exchange();

        ArgumentCaptor<UploadRequest> requests = ArgumentCaptor.forClass(UploadRequest.class);
        verify(uploadService, times(2)).upload(requests.capture());
        for (UploadRequest request : requests.getAllValues()) {
            assertThat(request.caller().id()).isEqualTo("ana");
            assertThat(request.caller().groups()).containsExactlyInAnyOrder("rh", "financeiro");
            assertThat(GroupNames.normalize(request.groups())).containsExactly("financeiro", "rh");
        }
    }

    @Test
    void groupNotAllowedAnswers403() {
        when(uploadService.upload(any())).thenThrow(new GroupNotAllowedException(new TreeSet<>(Set.of("financeiro"))));

        MvcTestResult result = upload(pdf());

        assertProblem(result, HttpStatus.FORBIDDEN, "Grupo não permitido");
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("Você não participa do grupo financeiro");
    }

    @Test
    void invalidGroupsAnswer400() {
        when(uploadService.upload(any())).thenThrow(new InvalidGroupsException("No máximo 20 grupos por documento"));

        assertProblem(upload(pdf()), HttpStatus.BAD_REQUEST, "Grupos inválidos");
    }

    private MvcTestResult upload(MockMultipartFile file) {
        return mvc.post().uri("/v1/documents").multipart().file(file).exchange();
    }

    private static void assertProblem(MvcTestResult result, HttpStatus status, String title) {
        assertThat(result).hasStatus(status).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo(title);
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(status.value());
        assertThat(result).bodyJson().extractingPath("$.instance").isEqualTo("/v1/documents");
    }

    private static MockMultipartFile pdf() {
        return new MockMultipartFile("file", "regras.pdf", "application/pdf", "%PDF-1.4".getBytes());
    }
}
