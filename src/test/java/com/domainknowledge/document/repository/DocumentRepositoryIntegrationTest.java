package com.domainknowledge.document.repository;

import static com.domainknowledge.support.DocumentFixtures.newDocument;
import static com.domainknowledge.support.DocumentFixtures.randomSha256;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.model.NewDocument;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.support.DocumentFixtures;
import com.domainknowledge.support.IntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

/**
 * Confere que as migrations e a entidade batem (o Hibernate valida o schema
 * na subida), que o banco barra o mesmo hash duas vezes do mesmo dono, e o
 * filtro de leitura da listagem (spec 004).
 */
@IntegrationTest
class DocumentRepositoryIntegrationTest {

    @Autowired
    DocumentRepository repository;

    @Autowired
    DocumentLifecycle lifecycle;

    @BeforeEach
    void cleanTable() {
        repository.deleteAllInBatch();
    }

    @Test
    void savesAndReadsBackANewDocument() {
        NewDocument data = newDocument();
        Instant now = Instant.parse("2026-11-22T10:15:30.123456789Z");

        repository.save(Document.received(data, now));

        Document saved = repository.findById(data.id()).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(DocumentStatus.RECEIVED);
        assertThat(saved.getVersion()).isEqualTo(1);
        assertThat(saved.getSha256()).isEqualTo(data.sha256());
        assertThat(saved.getStorageKey()).isEqualTo(data.storageKey());
        assertThat(saved.getErrorMessage()).isNull();
        assertThat(saved.getCreatedAt()).isEqualTo(Instant.parse("2026-11-22T10:15:30.123456Z"));
        assertThat(saved.getUpdatedAt()).isEqualTo(saved.getCreatedAt());
    }

    /** Spec 004: dono e grupos, os grupos como {@code text[]} do Postgres. */
    @Test
    void savesAndReadsBackTheOwnerAndTheGroups() {
        NewDocument data = DocumentFixtures.ownedBy("ana", "financeiro", "rh");

        repository.save(Document.received(data, Instant.now()));

        Document saved = repository.findById(data.id()).orElseThrow();
        assertThat(saved.getUploadedBy()).isEqualTo("ana");
        assertThat(saved.getGroups()).containsExactly("financeiro", "rh");
    }

    @Test
    void findsDocumentByHashAndOwner() {
        NewDocument data = DocumentFixtures.ownedBy("ana");
        String sha256 = data.sha256();
        repository.save(Document.received(data, Instant.now()));

        assertThat(repository.findBySha256AndUploadedBy(sha256, "ana")).isPresent();
        assertThat(repository.findBySha256AndUploadedBy(sha256, "bia")).isEmpty();
        assertThat(repository.findBySha256AndUploadedBy(randomSha256(), "ana")).isEmpty();
    }

    @Test
    void rejectsTheSameHashTwice() {
        String sha256 = randomSha256();
        repository.saveAndFlush(Document.received(newDocument(sha256), Instant.now()));

        assertThatThrownBy(() -> repository.saveAndFlush(Document.received(newDocument(sha256), Instant.now())))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /**
     * Spec 004, RF3: o filtro em SQL com os mesmos casos do
     * {@code DocumentTest} pro {@code Document.isReadableBy}.
     */
    @Test
    void listsOnlyWhatTheCallerReads() {
        Document own = save(DocumentFixtures.ownedBy("ana"), 1);
        Document finance = save(DocumentFixtures.ownedBy("ana", "financeiro", "rh"), 2);
        Document old = save(DocumentFixtures.ownedBy(null, "todos"), 3);

        assertThat(readable("ana")).containsExactly(finance.getId(), own.getId());
        assertThat(readable("bia")).isEmpty();
        assertThat(readable("bia", "rh")).containsExactly(finance.getId());
        assertThat(readable("bia", "juridico", "financeiro")).containsExactly(finance.getId());
        assertThat(readable("bia", "juridico")).isEmpty();
        assertThat(readable("bia", "todos")).containsExactly(old.getId());
    }

    /** O filtro de status soma com o de leitura; mais recentes primeiro, e a contagem só do que a pessoa lê. */
    @Test
    void filtersByStatusAndPagesTheReadableOnes() {
        Document first = save(DocumentFixtures.ownedBy("ana"), 1);
        Document second = save(DocumentFixtures.ownedBy("ana"), 2);
        Document third = save(DocumentFixtures.ownedBy("ana"), 3);
        save(DocumentFixtures.ownedBy("bia"), 4);
        lifecycle.markQueued(second.getId());

        Page<Document> page = repository.findReadable(null, "ana", new String[0], PageRequest.of(0, 2));
        assertThat(page.getContent()).extracting(Document::getId).containsExactly(third.getId(), second.getId());
        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(repository.findReadable(null, "ana", new String[0], PageRequest.of(1, 2)).getContent())
                .extracting(Document::getId).containsExactly(first.getId());

        assertThat(repository.findReadable("QUEUED", "ana", new String[0], PageRequest.of(0, 10)).getContent())
                .extracting(Document::getId).containsExactly(second.getId());
    }

    /** Documento salvo com {@code createdAt} em minutos crescentes, pra ordem da listagem ser conhecida. */
    private Document save(NewDocument data, int minute) {
        return repository.save(Document.received(data, Instant.parse("2026-12-05T10:00:00Z").plusSeconds(60L * minute)));
    }

    private List<UUID> readable(String callerId, String... callerGroups) {
        return repository.findReadable(null, callerId, callerGroups, PageRequest.of(0, 10)).getContent().stream()
                .map(Document::getId).toList();
    }
}
