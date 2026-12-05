package com.domainknowledge.indexing.repository;

import com.domainknowledge.indexing.model.Chunk;
import com.domainknowledge.indexing.model.NewChunk;
import com.domainknowledge.indexing.model.SimilarChunk;
import com.domainknowledge.shared.model.Caller;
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
import org.springframework.transaction.annotation.Transactional;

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
     * A busca por similaridade com o filtro de leitura (spec 004, RF4):
     * documentos {@code INDEXED}, na versão atual, com vetores do mesmo modelo
     * da pergunta, e que a pessoa lê (a regra do {@code Document.isReadableBy}).
     * O pgvector usa a mesma ordem pra decidir o que é "mais parecido" e o que
     * entra no índice HNSW: {@code <=>} é a distância de cosseno (0 = mesma
     * direção, 2 = oposta), e a similaridade é {@code 1 - distância}.
     *
     * <p>Os grupos vão como array; o driver manda {@code String[]} como
     * {@code varchar[]}, e o {@code &&} pede os dois lados do mesmo tipo:
     * daí o {@code cast} pra {@code text[]}. Visível no pacote pro teste do
     * plano de execução usar a mesma consulta.
     */
    static final String FIND_SIMILAR_SQL = """
            select c.document_id, d.title, c.chunk_index, c.content, c.page_start, c.page_end,
                   1 - (c.embedding <=> cast(:query as vector)) as score
              from chunk c
              join document d on d.id = c.document_id and d.version = c.document_version
             where d.status = 'INDEXED' and c.embedding_model = :model
               and (d.uploaded_by = :callerId or d.groups && cast(:callerGroups as text[]))
             order by c.embedding <=> cast(:query as vector)
             limit :limit
            """;

    /**
     * Os {@code limit} trechos mais parecidos com o vetor da pergunta, do mais
     * pro menos parecido, entre os que a pessoa lê ({@link #FIND_SIMILAR_SQL}).
     *
     * <p>Pré-filtro, não pós-filtro (spec 004, RF4 e RNF1): o top-k é dos
     * {@code limit} mais parecidos <em>entre os permitidos</em>. Quando o
     * Postgres usa o índice HNSW, ele pega os candidatos mais próximos no
     * grafo ({@code hnsw.ef_search}, 40 por padrão) e só depois aplica o
     * {@code WHERE}; se a maior parte for de documentos que a pessoa não lê,
     * sobram menos que {@code limit}. Com {@code hnsw.iterative_scan}, o índice
     * continua andando no grafo até completar o {@code limit} (ou visitar
     * {@code hnsw.max_scan_tuples}, 20 mil). {@code strict_order} devolve na
     * ordem exata da distância.
     *
     * <p>O {@code set local} vale só até o fim da transação: por isso o método
     * abre uma (ou entra na de quem chamou), e nada muda pro resto do banco.
     */
    @Transactional(readOnly = true)
    public List<SimilarChunk> findSimilar(float[] query, String embeddingModel, Caller caller, int limit) {
        jdbcClient.sql("set local hnsw.iterative_scan = strict_order").update();
        return jdbcClient.sql(FIND_SIMILAR_SQL)
                .param("query", toVectorLiteral(query))
                .param("model", embeddingModel)
                .param("callerId", caller.id())
                .param("callerGroups", caller.groups().toArray(String[]::new))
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
