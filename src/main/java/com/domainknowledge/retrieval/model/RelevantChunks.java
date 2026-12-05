package com.domainknowledge.retrieval.model;

import com.domainknowledge.indexing.model.SimilarChunk;
import java.time.Duration;
import java.util.List;
import lombok.Builder;

/**
 * Os trechos acima do limiar de similaridade, e o que o log da pergunta
 * mostra sobre a recuperação (spec 003, RNF5).
 *
 * @param chunks        os relevantes, do mais pro menos parecido; vazia se
 *                      nenhum passou do limiar
 * @param found         quantos o banco devolveu antes do limiar (o top-k)
 * @param bestScore     o score do mais parecido, antes do limiar; nulo se o
 *                      banco não devolveu nenhum
 * @param embeddingTime quanto levou o embedding da pergunta
 * @param searchTime    quanto levou a busca no banco
 */
@Builder
public record RelevantChunks(List<SimilarChunk> chunks, int found, Double bestScore,
        Duration embeddingTime, Duration searchTime) {

    public boolean isEmpty() {
        return chunks.isEmpty();
    }
}
