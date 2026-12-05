package com.domainknowledge.ingestion.service;

import static com.domainknowledge.support.DocumentFixtures.documentIn;
import static com.domainknowledge.document.model.DocumentStatus.FAILED;
import static com.domainknowledge.document.model.DocumentStatus.QUEUED;
import static com.domainknowledge.document.model.DocumentStatus.RECEIVED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.domainknowledge.document.exception.DuplicateDocumentException;
import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.model.NewDocument;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.document.service.DocumentQueryService;
import com.domainknowledge.infrastructure.storage.model.ObjectUpload;
import com.domainknowledge.infrastructure.storage.service.ObjectStorage;
import com.domainknowledge.ingestion.exception.EmptyFileException;
import com.domainknowledge.ingestion.exception.EventPublishException;
import com.domainknowledge.ingestion.exception.GroupNotAllowedException;
import com.domainknowledge.ingestion.exception.InvalidGroupsException;
import com.domainknowledge.ingestion.exception.UnsupportedDocumentTypeException;
import com.domainknowledge.ingestion.messaging.IngestionProducer;
import com.domainknowledge.ingestion.model.DocumentUploadedEvent;
import com.domainknowledge.ingestion.model.UploadRequest;
import com.domainknowledge.ingestion.model.UploadResult;
import com.domainknowledge.shared.model.Caller;
import com.domainknowledge.shared.util.ContentHasher;
import com.domainknowledge.support.IngestionFixtures;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ClassPathResource;

/**
 * Regras do upload com dublês: storage, banco e Kafka são mocks; o detector de
 * tipo é o de verdade, sobre as fixtures.
 */
class DocumentUploadServiceTest {

    private static final String OWNER = IngestionFixtures.TEST_CALLER.id();

    private final ObjectStorage storage = mock(ObjectStorage.class);
    private final DocumentLifecycle lifecycle = mock(DocumentLifecycle.class);
    private final DocumentQueryService documents = mock(DocumentQueryService.class);
    private final IngestionProducer producer = mock(IngestionProducer.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-22T14:03:00Z"), ZoneOffset.UTC);

    private DocumentUploadService service;

    @BeforeEach
    void setUp() {
        service = new DocumentUploadService(new ContentTypeDetector(), storage, lifecycle, documents, producer, clock);
    }

    @Test
    void newDocumentIsStoredRegisteredPublishedAndQueued() throws IOException {
        Document registered = documentIn(RECEIVED);
        when(documents.findBySha256AndOwner(anyString(), eq(OWNER))).thenReturn(Optional.empty());
        when(lifecycle.register(any())).thenReturn(registered);
        when(documents.getById(registered.getId())).thenReturn(registered);

        UploadResult result = service.upload(request("sample.pdf", "regras.pdf", null));

        assertThat(result).isInstanceOf(UploadResult.Accepted.class);
        var order = inOrder(storage, lifecycle, producer);
        ArgumentCaptor<ObjectUpload> upload = ArgumentCaptor.forClass(ObjectUpload.class);
        order.verify(storage).put(upload.capture(), any(InputStream.class));
        ArgumentCaptor<NewDocument> data = ArgumentCaptor.forClass(NewDocument.class);
        order.verify(lifecycle).register(data.capture());
        order.verify(producer).publish(any(DocumentUploadedEvent.class));
        order.verify(lifecycle).markQueued(registered.getId());

        String expectedHash;
        try (InputStream in = new ClassPathResource("fixtures/sample.pdf").getInputStream()) {
            expectedHash = ContentHasher.sha256(in);
        }
        assertThat(data.getValue().sha256()).isEqualTo(expectedHash);
        assertThat(data.getValue().title()).isEqualTo("regras.pdf");
        assertThat(data.getValue().contentType()).isEqualTo("application/pdf");
        assertThat(data.getValue().storageKey())
                .isEqualTo("documents/" + data.getValue().id() + "/v1/original.pdf")
                .isEqualTo(upload.getValue().key());
        assertThat(upload.getValue().sha256()).isEqualTo(expectedHash);
    }

    @Test
    void usesTheGivenTitleWhenPresent() throws IOException {
        Document registered = documentIn(RECEIVED);
        when(documents.findBySha256AndOwner(anyString(), eq(OWNER))).thenReturn(Optional.empty());
        when(lifecycle.register(any())).thenReturn(registered);
        when(documents.getById(registered.getId())).thenReturn(registered);

        service.upload(request("sample.docx", "regras.docx", "  Regras completas  "));

        ArgumentCaptor<NewDocument> data = ArgumentCaptor.forClass(NewDocument.class);
        verify(lifecycle).register(data.capture());
        assertThat(data.getValue().title()).isEqualTo("Regras completas");
        assertThat(data.getValue().storageKey()).endsWith("/v1/original.docx");
    }

    @Test
    void emptyFileIsRejectedBeforeAnything() throws IOException {
        assertThatThrownBy(() -> service.upload(request("empty.pdf", "empty.pdf", null)))
                .isInstanceOf(EmptyFileException.class);
        verifyNoInteractions(storage, lifecycle, documents, producer);
    }

    @Test
    void unsupportedTypeIsRejectedBeforeAnything() throws IOException {
        assertThatThrownBy(() -> service.upload(request("fake.pdf", "fake.pdf", null)))
                .isInstanceOf(UnsupportedDocumentTypeException.class);
        verifyNoInteractions(storage, lifecycle, documents, producer);
    }

    @ParameterizedTest(name = "duplicado em {0}")
    @EnumSource(value = DocumentStatus.class, names = {"QUEUED", "PROCESSING", "INDEXED"})
    void duplicateAlreadyInPipelineIsReturnedWithoutPublishing(DocumentStatus status) throws IOException {
        Document existing = documentIn(status);
        when(documents.findBySha256AndOwner(anyString(), eq(OWNER))).thenReturn(Optional.of(existing));

        UploadResult result = service.upload(request("sample.pdf", "regras.pdf", null));

        assertThat(result).isEqualTo(new UploadResult.AlreadyExists(existing));
        verifyNoInteractions(storage, producer);
        verify(lifecycle, never()).register(any());
    }

    @Test
    void failedDuplicateIsRequeuedWithoutStoringAgain() throws IOException {
        Document existing = documentIn(FAILED);
        when(documents.findBySha256AndOwner(anyString(), eq(OWNER))).thenReturn(Optional.of(existing));
        when(lifecycle.resetForRetry(existing.getId())).thenReturn(true);
        when(documents.getById(existing.getId())).thenReturn(existing);

        UploadResult result = service.upload(request("sample.pdf", "regras.pdf", null));

        assertThat(result).isInstanceOf(UploadResult.Accepted.class);
        var order = inOrder(lifecycle, producer);
        order.verify(lifecycle).resetForRetry(existing.getId());
        order.verify(producer).publish(any(DocumentUploadedEvent.class));
        order.verify(lifecycle).markQueued(existing.getId());
        verifyNoInteractions(storage);
    }

    @Test
    void publishFailureLeavesTheDocumentReceived() throws IOException {
        Document registered = documentIn(RECEIVED);
        when(documents.findBySha256AndOwner(anyString(), eq(OWNER))).thenReturn(Optional.empty());
        when(lifecycle.register(any())).thenReturn(registered);
        doThrow(new EventPublishException(registered.getId(), new RuntimeException("broker fora")))
                .when(producer).publish(any());

        assertThatThrownBy(() -> service.upload(request("sample.pdf", "regras.pdf", null)))
                .isInstanceOf(EventPublishException.class);
        verify(lifecycle, never()).markQueued(any());
    }

    @Test
    void concurrentRegistrationOfTheSameFileIsTreatedAsDuplicate() throws IOException {
        Document winner = documentIn(QUEUED);
        when(documents.findBySha256AndOwner(anyString(), eq(OWNER))).thenReturn(Optional.empty(), Optional.of(winner));
        when(lifecycle.register(any())).thenThrow(new DuplicateDocumentException("x", null));

        UploadResult result = service.upload(request("sample.pdf", "regras.pdf", null));

        assertThat(result).isEqualTo(new UploadResult.AlreadyExists(winner));
        verifyNoInteractions(producer);
    }

    /** Spec 004, RF2: quem envia vira o dono, com os grupos normalizados. */
    @Test
    void theCallerBecomesTheOwnerWithTheNormalizedGroups() throws IOException {
        Document registered = documentIn(RECEIVED);
        when(documents.findBySha256AndOwner(anyString(), eq("ana"))).thenReturn(Optional.empty());
        when(lifecycle.register(any())).thenReturn(registered);
        when(documents.getById(registered.getId())).thenReturn(registered);

        service.upload(request(caller("ana", "financeiro", "rh"), " RH ", "financeiro,rh"));

        ArgumentCaptor<NewDocument> data = ArgumentCaptor.forClass(NewDocument.class);
        verify(lifecycle).register(data.capture());
        assertThat(data.getValue().uploadedBy()).isEqualTo("ana");
        assertThat(data.getValue().groups()).containsExactly("financeiro", "rh");
    }

    @Test
    void withoutGroupsOnlyTheOwnerReads() throws IOException {
        Document registered = documentIn(RECEIVED);
        when(documents.findBySha256AndOwner(anyString(), eq("ana"))).thenReturn(Optional.empty());
        when(lifecycle.register(any())).thenReturn(registered);
        when(documents.getById(registered.getId())).thenReturn(registered);

        service.upload(request(caller("ana", "rh")));

        ArgumentCaptor<NewDocument> data = ArgumentCaptor.forClass(NewDocument.class);
        verify(lifecycle).register(data.capture());
        assertThat(data.getValue().groups()).isEmpty();
    }

    /** Spec 004, A2: grupo de que a pessoa não participa → nada é lido, gravado nem publicado. */
    @Test
    void groupTheCallerIsNotInIsRejectedBeforeAnything() throws IOException {
        assertThatThrownBy(() -> service.upload(request(caller("ana", "rh"), "rh", "Financeiro", "juridico")))
                .isInstanceOf(GroupNotAllowedException.class)
                .hasMessage("Você não participa dos grupos financeiro, juridico");
        verifyNoInteractions(storage, lifecycle, documents, producer);
    }

    @Test
    void tooManyGroupsOrTooLongNameIsRejectedBeforeAnything() throws IOException {
        String[] many = IntStream.rangeClosed(1, 21).mapToObj(i -> "g" + i).toArray(String[]::new);
        assertThatThrownBy(() -> service.upload(request(caller("ana", many), many)))
                .isInstanceOf(InvalidGroupsException.class)
                .hasMessage("No máximo 20 grupos por documento");
        String longName = "g".repeat(101);
        assertThatThrownBy(() -> service.upload(request(caller("ana", longName), longName)))
                .isInstanceOf(InvalidGroupsException.class)
                .hasMessage("Nome de grupo com mais de 100 caracteres");
        verifyNoInteractions(storage, lifecycle, documents, producer);
    }

    private static Caller caller(String id, String... groups) {
        return Caller.builder().id(id).groups(Set.of(groups)).build();
    }

    private static UploadRequest request(Caller caller, String... groups) throws IOException {
        ClassPathResource resource = new ClassPathResource("fixtures/sample.pdf");
        return UploadRequest.builder().caller(caller)
                .groups(List.of(groups))
                .originalFilename("regras.pdf")
                .sizeBytes(resource.contentLength())
                .content(resource)
                .build();
    }

    private static UploadRequest request(String fixture, String filename, String title) throws IOException {
        ClassPathResource resource = new ClassPathResource("fixtures/" + fixture);
        return UploadRequest.builder().caller(IngestionFixtures.TEST_CALLER)
                .originalFilename(filename)
                .title(title)
                .sizeBytes(resource.contentLength())
                .content(resource)
                .build();
    }
}
