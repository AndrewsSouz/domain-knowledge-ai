package com.domainknowledge.document.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.domainknowledge.support.DocumentFixtures;
import com.domainknowledge.support.IntegrationTest;
import java.sql.Array;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Spec 004, RF6 e RF8: a V3 roda sobre um banco da 0.3.0. Banco novo no mesmo
 * container, com o Flyway parado na V2, um documento inserido como a 0.3.0
 * inseria (sem dono), e só então a V3.
 */
@IntegrationTest
class DocumentGroupsMigrationIntegrationTest {

    @Autowired
    PostgreSQLContainer postgres;

    private String url;
    private JdbcClient jdbc;

    @BeforeEach
    void databaseAtV2() throws SQLException {
        String database = "migration_v3_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection connection = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                Statement statement = connection.createStatement()) {
            statement.execute("create database " + database);
        }
        url = postgres.getJdbcUrl().replaceFirst("/" + postgres.getDatabaseName() + "(\\?|$)", "/" + database + "$1");
        flyway("2").migrate();
        jdbc = JdbcClient.create(new DriverManagerDataSource(url, postgres.getUsername(), postgres.getPassword()));
    }

    @Test
    void documentsFromBeforeGoToTheDefaultGroup() {
        UUID id = insert(DocumentFixtures.randomSha256(), null);

        flyway("latest").migrate();

        assertThat(groupsOf(id)).containsExactly("todos");
    }

    /** {@code nulls not distinct}: dois documentos sem dono e o mesmo hash continuam barrados. */
    @Test
    void sameFileWithoutOwnerTwiceIsStillADuplicate() {
        String sha256 = DocumentFixtures.randomSha256();
        insert(sha256, null);
        flyway("latest").migrate();

        assertThatThrownBy(() -> insert(sha256, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_document_sha256_uploaded_by");
    }

    /** RF6: duplicado por dono. */
    @Test
    void sameFileIsADuplicateOnlyForTheSameOwner() {
        String sha256 = DocumentFixtures.randomSha256();
        flyway("latest").migrate();
        insert(sha256, "ana");

        insert(sha256, "bia");
        assertThatThrownBy(() -> insert(sha256, "ana"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_document_sha256_uploaded_by");
    }

    private Flyway flyway(String target) {
        return Flyway.configure()
                .dataSource(url, postgres.getUsername(), postgres.getPassword())
                .target(target)
                .load();
    }

    /** As colunas que existem desde a V1, como a 0.3.0 gravava. */
    private UUID insert(String sha256, String uploadedBy) {
        UUID id = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();
        jdbc.sql("""
                        insert into document (id, title, original_filename, content_type, size_bytes, sha256,
                                              storage_key, status, uploaded_by, created_at, updated_at)
                        values (:id, 'Regras', 'regras.pdf', 'application/pdf', 10, :sha256,
                                :key, 'INDEXED', :uploadedBy, :now, :now)
                        """)
                .param("id", id)
                .param("sha256", sha256)
                .param("key", "documents/" + id + "/v1/original.pdf")
                .param("uploadedBy", uploadedBy)
                .param("now", now)
                .update();
        return id;
    }

    private List<String> groupsOf(UUID id) {
        return jdbc.sql("select groups from document where id = :id").param("id", id)
                .query((rs, row) -> toList(rs.getArray("groups")))
                .single();
    }

    private static List<String> toList(Array array) throws SQLException {
        return List.of((String[]) array.getArray());
    }
}
