package com.domainknowledge.retrieval.model;

import com.domainknowledge.indexing.model.SimilarChunk;
import java.util.List;
import lombok.Builder;

/**
 * Resposta da busca: os trechos mais parecidos com a pergunta, do mais pro
 * menos parecido, cada um com o documento de origem e o score (similaridade
 * de cosseno, 1 = mesmo sentido).
 */
@Builder
public record SearchResult(List<SimilarChunk> results) {
}
