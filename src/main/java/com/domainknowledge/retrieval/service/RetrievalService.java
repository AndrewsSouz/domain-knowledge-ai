package com.domainknowledge.retrieval.service;

import com.domainknowledge.indexing.model.SimilarChunk;
import com.domainknowledge.indexing.service.ChunkQueryService;
import com.domainknowledge.infrastructure.ai.service.EmbeddingService;
import com.domainknowledge.retrieval.config.RetrievalProperties;
import com.domainknowledge.retrieval.exception.InvalidSearchException;
import com.domainknowledge.retrieval.model.RelevantChunks;
import com.domainknowledge.retrieval.model.SearchRequest;
import com.domainknowledge.retrieval.model.SearchResult;
import com.domainknowledge.shared.model.Caller;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Recuperação dos trechos, sem LLM (ADR 0010): a pergunta vira embedding e o
 * banco devolve os trechos de vetor mais próximo (top-k por similaridade de
 * cosseno). É a primeira metade do RAG; a resposta pelo LLM fica no domínio
 * {@code chat}, que pede os trechos relevantes aqui.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RetrievalService {

    private final EmbeddingService embeddings;
    private final ChunkQueryService chunks;
    private final RetrievalProperties properties;
    private final Clock clock;
    private final ObservationRegistry observations;

    /**
     * O top-k completo, sem o limiar (spec 002, RF10): é o que mostra o score
     * de cada trecho e serviu pra calibrar o limiar. Só trechos de documentos
     * que a pessoa lê (spec 004, RF4).
     *
     * @throws InvalidSearchException se o {@code topK} está fora de 1 a {@code retrieval.max-top-k}
     * @throws com.domainknowledge.infrastructure.ai.exception.EmbeddingException
     *         se o provedor recusou a pergunta
     */
    public SearchResult search(SearchRequest request, Caller caller) {
        int topK = resolveTopK(request.topK());
        float[] vector = embeddings.embedQuery(request.query());
        // Só vetores do mesmo modelo da pergunta se comparam (spec 002, RNF3).
        List<SimilarChunk> results = chunks.findSimilar(vector, embeddings.model(), caller, topK);
        log.info("Busca com topK {}: {} trechos", topK, results.size());
        return SearchResult.builder().results(results).build();
    }

    /**
     * Só os trechos acima do limiar de similaridade (spec 003, RF3), do mais
     * pro menos parecido, com o que o log da pergunta precisa (spec 003,
     * RNF5). Nenhum acima do limiar: lista vazia. Só trechos de documentos que
     * a pessoa lê (spec 004, RF4): o trecho proibido não chega ao LLM.
     *
     * @throws InvalidSearchException se o {@code topK} está fora de 1 a {@code retrieval.max-top-k}
     * @throws com.domainknowledge.infrastructure.ai.exception.EmbeddingException
     *         se o provedor recusou a pergunta
     */
    public RelevantChunks findRelevant(String question, Integer requestedTopK, Caller caller) {
        int topK = resolveTopK(requestedTopK);
        Instant start = clock.instant();
        float[] vector = Observation.createNotStarted("dka.question.embedding", observations)
                .contextualName("question embedding")
                .observe(() -> embeddings.embedQuery(question));
        Instant embedded = clock.instant();
        List<SimilarChunk> found = Observation.createNotStarted("dka.question.retrieval", observations)
                .contextualName("question retrieval")
                .observe(() -> chunks.findSimilar(vector, embeddings.model(), caller, topK));
        Instant searched = clock.instant();
        return RelevantChunks.builder()
                .chunks(found.stream().filter(chunk -> chunk.score() >= properties.similarityThreshold()).toList())
                .found(found.size())
                .bestScore(found.isEmpty() ? null : found.getFirst().score())
                .embeddingTime(Duration.between(start, embedded))
                .searchTime(Duration.between(embedded, searched))
                .build();
    }

    /** O {@code topK} do pedido, ou o padrão; a mesma regra na busca e na pergunta (spec 003, RF1). */
    private int resolveTopK(Integer requested) {
        int topK = requested == null ? properties.defaultTopK() : requested;
        if (topK < 1 || topK > properties.maxTopK()) {
            throw new InvalidSearchException("O topK deve ficar entre 1 e %d".formatted(properties.maxTopK()));
        }
        return topK;
    }
}
