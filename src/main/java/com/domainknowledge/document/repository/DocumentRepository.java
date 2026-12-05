package com.domainknowledge.document.repository;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.model.DocumentStatusCount;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/**
 * Acesso à tabela {@code document}. Só o pacote {@code document} usa (ADR
 * 0002); os outros pacotes passam pelo {@code DocumentLifecycle}.
 */
public interface DocumentRepository extends JpaRepository<Document, UUID> {

    Optional<Document> findBySha256AndUploadedBy(String sha256, String uploadedBy);

    /**
     * Página dos documentos que a pessoa lê (spec 004, RF3 e RF5): o dono, ou
     * quem participa de algum dos grupos ({@code &&}: os dois arrays têm algum
     * elemento em comum, e usa o índice GIN de {@code groups}). É a mesma
     * regra do {@code Document.isReadableBy}, e da busca vetorial no
     * {@code ChunkRepository}.
     *
     * <p>SQL nativo porque o JPQL não tem o {@code &&} do Postgres. A ordem
     * fica no SQL (mais recentes primeiro; o id desempata, pra paginação não
     * repetir nem pular linha): o {@code Pageable} vem sem ordenação, só com
     * página e tamanho.
     *
     * @param status       {@code null} lista todos
     * @param callerGroups vazio: só os documentos de que a pessoa é dona
     */
    @Query(value = """
            select * from document d
             where (cast(:status as varchar) is null or d.status = cast(:status as varchar))
               and (d.uploaded_by = :callerId or d.groups && cast(:callerGroups as text[]))
             order by d.created_at desc, d.id
            """,
            countQuery = """
            select count(*) from document d
             where (cast(:status as varchar) is null or d.status = cast(:status as varchar))
               and (d.uploaded_by = :callerId or d.groups && cast(:callerGroups as text[]))
            """,
            nativeQuery = true)
    Page<Document> findReadable(String status, String callerId, String[] callerGroups, Pageable pageable);

    /** Quantos documentos há em cada status; status sem documento não aparece (spec 007, RF5). */
    @Query("""
            select new com.domainknowledge.document.model.DocumentStatusCount(d.status, count(d))
              from Document d
             group by d.status
            """)
    List<DocumentStatusCount> countByStatus();

    /**
     * Muda o status só se o documento estiver num dos estados de origem.
     * A checagem e a escrita são o mesmo comando no banco, então duas
     * transições concorrentes não passam as duas: a segunda espera o lock da
     * linha, reavalia o {@code WHERE} e não muda nada.
     *
     * <p>{@code errorMessage} é sempre sobrescrito: só existe em
     * {@code FAILED}, e toda saída de {@code FAILED} limpa o erro.
     *
     * @return linhas alteradas: 1 se a transição valeu, 0 se não
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Document d
               set d.status = :to, d.errorMessage = :errorMessage, d.updatedAt = :now
             where d.id = :id and d.status in :from
            """)
    int transition(UUID id, Collection<DocumentStatus> from, DocumentStatus to, String errorMessage, Instant now);
}
