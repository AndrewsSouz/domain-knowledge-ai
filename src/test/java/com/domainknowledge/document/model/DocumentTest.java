package com.domainknowledge.document.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.shared.model.Caller;
import com.domainknowledge.support.DocumentFixtures;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Spec 004, RF3 e A7: quem lê um documento. */
class DocumentTest {

    @Test
    void theOwnerReadsEvenWithoutGroups() {
        Document document = received(DocumentFixtures.ownedBy("ana"));

        assertThat(document.isReadableBy(caller("ana"))).isTrue();
        assertThat(document.isReadableBy(caller("bia"))).isFalse();
    }

    @Test
    void someoneInOneOfTheGroupsReads() {
        Document document = received(DocumentFixtures.ownedBy("ana", "financeiro", "rh"));

        assertThat(document.isReadableBy(caller("bia", "rh"))).isTrue();
        assertThat(document.isReadableBy(caller("bia", "juridico", "financeiro"))).isTrue();
        assertThat(document.isReadableBy(caller("bia", "juridico"))).isFalse();
        assertThat(document.isReadableBy(caller("bia"))).isFalse();
    }

    /** RF8: o documento anterior à 0.4.0 não tem dono; a V3 põe ele no {@code todos}. */
    @Test
    void documentWithoutOwnerIsReadOnlyThroughTheGroups() {
        Document document = received(DocumentFixtures.ownedBy(null, "todos"));

        assertThat(document.isReadableBy(caller("bia", "todos"))).isTrue();
        assertThat(document.isReadableBy(caller("bia", "rh"))).isFalse();
    }

    @Test
    void groupsAreKeptInTheDocument() {
        Document document = received(DocumentFixtures.ownedBy("ana", "financeiro", "rh"));

        assertThat(document.getUploadedBy()).isEqualTo("ana");
        assertThat(document.getGroups()).containsExactly("financeiro", "rh");
    }

    private static Document received(NewDocument data) {
        return Document.received(data, DocumentFixtures.CREATED_AT);
    }

    private static Caller caller(String id, String... groups) {
        return Caller.builder().id(id).groups(Set.of(groups)).build();
    }
}
