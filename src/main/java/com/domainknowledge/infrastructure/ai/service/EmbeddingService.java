package com.domainknowledge.infrastructure.ai.service;

import com.domainknowledge.infrastructure.ai.config.EmbeddingProperties;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingInterruptedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingUnavailableException;
import com.domainknowledge.infrastructure.ai.integration.EmbeddingIntegration;
import com.domainknowledge.infrastructure.ai.model.EmbeddingPurpose;
import com.domainknowledge.shared.util.Sleeper;
import com.domainknowledge.shared.util.TokenEstimator;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Gera os embeddings de muitos textos respeitando o provedor (spec 002, RF7;
 * plan 002 §6.4):
 *
 * <ul>
 *   <li>divide em lotes de {@code ai.embedding.batch-size} textos;</li>
 *   <li>antes de cada lote, espera o limite por minuto ({@link EmbeddingRateLimiter});</li>
 *   <li>lote recusado pelo limite por minuto ({@code 429}): espera o que o
 *       provedor mandou e repete, até {@code ai.embedding.max-rate-limit-retries} vezes;</li>
 *   <li>provedor fora do ar: repete esperando 2, 4 e 8 s;</li>
 *   <li>o resto (cota do dia, chave inválida) sobe na hora.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmbeddingService {

    static final List<Duration> UNAVAILABLE_BACKOFF =
            List.of(Duration.ofSeconds(2), Duration.ofSeconds(4), Duration.ofSeconds(8));

    private final EmbeddingIntegration integration;
    private final EmbeddingRateLimiter rateLimiter;
    private final EmbeddingProperties properties;
    private final Sleeper sleeper;

    /** Modelo que gera os vetores, gravado em cada trecho (spec 002, RNF3). */
    public String model() {
        return integration.model();
    }

    /**
     * Um vetor por texto, na mesma ordem.
     *
     * @throws com.domainknowledge.infrastructure.ai.exception.EmbeddingException
     *         quando o provedor recusa de um jeito que esperar não resolve
     * @throws EmbeddingInterruptedException se a aplicação está desligando
     */
    public List<float[]> embed(List<String> texts, EmbeddingPurpose purpose) {
        List<float[]> vectors = new ArrayList<>(texts.size());
        try {
            for (int start = 0; start < texts.size(); start += properties.batchSize()) {
                List<String> batch = texts.subList(start, Math.min(start + properties.batchSize(), texts.size()));
                rateLimiter.acquire(batch.size(), tokens(batch));
                vectors.addAll(embedBatch(batch, purpose));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EmbeddingInterruptedException(e);
        }
        return vectors;
    }

    private List<float[]> embedBatch(List<String> batch, EmbeddingPurpose purpose) throws InterruptedException {
        int rateLimitRetries = 0;
        int unavailableRetries = 0;
        while (true) {
            try {
                return integration.embed(batch, purpose);
            } catch (EmbeddingRateLimitedException e) {
                if (rateLimitRetries == properties.maxRateLimitRetries()) {
                    throw new EmbeddingRateLimitedException(
                            "Limite por minuto do provedor de embedding continuou estourado depois de %d esperas"
                                    .formatted(rateLimitRetries), e.getRetryAfter(), e);
                }
                rateLimitRetries++;
                log.warn("Provedor de embedding recusou o lote pelo limite por minuto; esperando {} s ({}/{})",
                        e.getRetryAfter().toSeconds(), rateLimitRetries, properties.maxRateLimitRetries());
                sleeper.sleep(e.getRetryAfter());
            } catch (EmbeddingUnavailableException e) {
                if (unavailableRetries == UNAVAILABLE_BACKOFF.size()) {
                    throw new EmbeddingUnavailableException(
                            "Provedor de embedding indisponível depois de %d novas tentativas: %s"
                                    .formatted(unavailableRetries, e.getMessage()), e);
                }
                Duration wait = UNAVAILABLE_BACKOFF.get(unavailableRetries++);
                log.warn("Provedor de embedding indisponível ({}); tentando de novo em {} s ({}/{})",
                        e.getMessage(), wait.toSeconds(), unavailableRetries, UNAVAILABLE_BACKOFF.size());
                sleeper.sleep(wait);
            }
        }
    }

    private static int tokens(List<String> batch) {
        return batch.stream().mapToInt(TokenEstimator::tokens).sum();
    }
}
