package com.domainknowledge.document.repository;

import static com.domainknowledge.support.DocumentFixtures.newDocument;
import static com.domainknowledge.support.DocumentFixtures.randomSha256;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.model.NewDocument;
import com.domainknowledge.support.DocumentFixtures;
import com.domainknowledge.support.IntegrationTest;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Confere que as migrations e a entidade batem (o Hibernate valida o schema
 * na subida) e que o banco barra o mesmo hash duas vezes do mesmo dono.
 */
@IntegrationTest
class DocumentRepositoryIntegrationTest {

    @Autowired
    DocumentRepository repository;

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
}
