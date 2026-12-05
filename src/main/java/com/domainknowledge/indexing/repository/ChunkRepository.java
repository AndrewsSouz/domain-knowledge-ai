package com.domainknowledge.indexing.repository;

import com.domainknowledge.indexing.model.Chunk;
import com.domainknowledge.indexing.model.NewChunk;
import com.domainknowledge.indexing.model.SimilarChunk;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Acesso à tabela {@code chunk} com SQL direto (ADR 0008): o Hibernate não
 * conhece o tipo {@code vector} do pgvector, e centenas de trechos por
 * documento rendem mais num insert em lote. O vetor vai como texto
 * ({@code [0.1,0.2,...]}) convertido no próprio SQL.
 *
 * <p>Só o pacote {@code indexing} usa (ADR 0002); a busca do pacote
 * {@code retrieval} passa pelo serviço.
 */
@Repository
@RequiredArgsConstructor
public class ChunkRepository {

    private final JdbcTemplate jdbcTemplate;
    private final JdbcClient jdbcClient;

    /** Grava todos os trechos num lote só (um round-trip pro banco). */
    public void insertAll(List<NewChunk> chunks, Instant createdAt) {
        jdbcTemplate.batchUpdate("""
                insert into chunk (id, document_id, document_version, chunk_index, content,
                                   page_start, page_end, embedding, embedding_model, created_at)
                values (?, ?, ?, ?, ?, ?, ?, cast(? as vector), ?, ?)
                """, chunks, chunks.size(), (ps, chunk) -> bind(ps, chunk, createdAt));
    }

    /** @return quantos trechos foram apagados */
    public int deleteByDocument(UUID documentId, int documentVersion) {
        return jdbcClient.sql("delete from chunk where document_id = ? and document_version = ?")
                .params(documentId, documentVersion)
                .update();
    }

    /** Trechos de uma versão do documento, na ordem do documento. */
    public Page<Chunk> findByDocument(UUID documentId, int documentVersion, Pageable pageable) {
        List<Chunk> content = jdbcClient.sql("""
                        select chunk_index, content, page_start, page_end
                          from chunk
                         where document_id = ? and document_version = ?
                         order by chunk_index
                         limit ? offset ?
                        """)
                .params(documentId, documentVersion, pageable.getPageSize(), pageable.getOffset())
                .query((rs, row) -> Chunk.builder()
                        .index(rs.getInt("chunk_index"))
                        .content(rs.getString("content"))
                        .pageStart(rs.getObject("page_start", Integer.class))
                        .pageEnd(rs.getObject("page_end", Integer.class))
                        .build())
                .list();
        long total = jdbcClient.sql("select count(*) from chunk where document_id = ? and document_version = ?")
                .params(documentId, documentVersion)
                .query(Long.class)
                .single();
        return new PageImpl<>(content, pageable, total);
    }

    /**
     * Os {@code limit} trechos mais parecidos com o vetor da pergunta, do mais
     * pro menos parecido. Só entram documentos {@code INDEXED}, na versão
     * atual, e vetores do mesmo modelo da pergunta.
     *
     * <p>{@code <=>} é a distância de cosseno do pgvector (0 = mesma direção,
     * 2 = oposta); a similaridade é {@code 1 - distância}.
     */
    public List<SimilarChunk> findSimilar(float[] query, String embeddingModel, int limit) {
        String vector = toVectorLiteral(query);
        return jdbcClient.sql("""
                        select c.document_id, d.title, c.chunk_index, c.content, c.page_start, c.page_end,
                               1 - (c.embedding <=> cast(:query as vector)) as score
                          from chunk c
                          join document d on d.id = c.document_id and d.version = c.document_version
                         where d.status = 'INDEXED' and c.embedding_model = :model
                         order by c.embedding <=> cast(:query as vector)
                         limit :limit
                        """)
                .param("query", vector)
                .param("model", embeddingModel)
                .param("limit", limit)
                .query((rs, row) -> SimilarChunk.builder()
                        .documentId(rs.getObject("document_id", UUID.class))
                        .documentTitle(rs.getString("title"))
                        .chunkIndex(rs.getInt("chunk_index"))
                        .content(rs.getString("content"))
                        .pageStart(rs.getObject("page_start", Integer.class))
                        .pageEnd(rs.getObject("page_end", Integer.class))
                        .score(rs.getDouble("score"))
                        .build())
                .list();
    }

    private static void bind(PreparedStatement ps, NewChunk chunk, Instant createdAt) throws SQLException {
        ps.setObject(1, chunk.id());
        ps.setObject(2, chunk.documentId());
        ps.setInt(3, chunk.documentVersion());
        ps.setInt(4, chunk.index());
        ps.setString(5, chunk.content());
        ps.setObject(6, chunk.pageStart(), Types.INTEGER);
        ps.setObject(7, chunk.pageEnd(), Types.INTEGER);
        ps.setString(8, toVectorLiteral(chunk.embedding()));
        ps.setString(9, chunk.embeddingModel());
        ps.setTimestamp(10, Timestamp.from(createdAt));
    }

    /** Formato de texto do pgvector: {@code [0.1,0.2,0.3]}. */
    static String toVectorLiteral(float[] vector) {
        StringBuilder text = new StringBuilder(vector.length * 12).append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                text.append(',');
            }
            text.append(vector[i]);
        }
        return text.append(']').toString();
    }
}
