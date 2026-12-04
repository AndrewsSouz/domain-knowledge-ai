package com.domainknowledge.query.service;

import com.domainknowledge.indexing.model.SimilarChunk;
import com.domainknowledge.indexing.service.ChunkQueryService;
import com.domainknowledge.infrastructure.ai.service.EmbeddingService;
import com.domainknowledge.query.config.SearchProperties;
import com.domainknowledge.query.exception.InvalidSearchException;
import com.domainknowledge.query.model.SearchRequest;
import com.domainknowledge.query.model.SearchResult;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Busca semântica sem LLM (spec 002, RF10): a pergunta vira embedding e o
 * banco devolve os trechos de vetor mais próximo (top-k por similaridade de
 * cosseno). A fatia 3 reaproveita esta busca e só acrescenta o LLM em cima.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SemanticSearchService {

    private final EmbeddingService embeddings;
    private final ChunkQueryService chunks;
    private final SearchProperties properties;

    /**
     * @throws InvalidSearchException se o {@code topK} está fora de 1 a {@code search.max-top-k}
     * @throws com.domainknowledge.infrastructure.ai.exception.EmbeddingException
     *         se o provedor recusou a pergunta
     */
    public SearchResult search(SearchRequest request) {
        int topK = resolveTopK(request.topK());
        float[] vector = embeddings.embedQuery(request.query());
        // Só vetores do mesmo modelo da pergunta se comparam (spec 002, RNF3).
        List<SimilarChunk> results = chunks.findSimilar(vector, embeddings.model(), topK);
        log.info("Busca com topK {}: {} trechos", topK, results.size());
        return SearchResult.builder().results(results).build();
    }

    /**
     * O {@code topK} do pedido, ou o padrão; a mesma regra na busca e na
     * pergunta (spec 003, RF1).
     *
     * @throws InvalidSearchException se está fora de 1 a {@code search.max-top-k}
     */
    public int resolveTopK(Integer requested) {
        int topK = requested == null ? properties.defaultTopK() : requested;
        if (topK < 1 || topK > properties.maxTopK()) {
            throw new InvalidSearchException("O topK deve ficar entre 1 e %d".formatted(properties.maxTopK()));
        }
        return topK;
    }
}
