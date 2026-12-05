package com.domainknowledge.infrastructure.ai.service;

import com.domainknowledge.infrastructure.ai.config.EmbeddingProperties;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingInterruptedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingUnavailableException;
import com.domainknowledge.infrastructure.ai.integration.EmbeddingIntegration;
import com.domainknowledge.infrastructure.ai.model.EmbeddingPurpose;
import com.domainknowledge.shared.service.Sleeper;
import com.domainknowledge.shared.util.DurationFormat;
import com.domainknowledge.shared.util.TokenEstimator;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
 *
 * <p>Log do progresso (spec 002, RNF5): cada lote pronto, cada espera pelo
 * limite e um resumo no fim. Um documento grande leva minutos, e é pelo log
 * que se vê que o consumidor está vivo. O {@code documentId} entra pelo MDC.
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
    private final Clock clock;
    private final ObservationRegistry observations;
    private final MeterRegistry meters;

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
        if (texts.isEmpty()) {
            return List.of();
        }
        Instant start = clock.instant();
        int batches = Math.ceilDiv(texts.size(), properties.batchSize());
        Waits waits = new Waits(Timer.builder("dka.embedding.rate.limit.wait")
                .description("Espera pelo limite por minuto do provedor de embedding")
                .register(meters));
        List<float[]> vectors = new ArrayList<>(texts.size());
        try {
            for (int number = 1; number <= batches; number++) {
                int from = (number - 1) * properties.batchSize();
                List<String> batch = texts.subList(from, Math.min(from + properties.batchSize(), texts.size()));
                vectors.addAll(observedBatch(number, batches, batch, purpose, waits));
                log.info("Lote {}/{} pronto (textos: {}/{}, tempo: {})", number, batches, vectors.size(),
                        texts.size(), DurationFormat.format(Duration.between(start, clock.instant())));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EmbeddingInterruptedException(e);
        }
        log.info("Embeddings gerados (textos: {}, lotes: {}, tempo: {}, esperas pelo limite: {}, tempo esperando: {})",
                texts.size(), batches, DurationFormat.format(Duration.between(start, clock.instant())),
                waits.count, DurationFormat.format(waits.total));
        return vectors;
    }

    /**
     * Vetor de uma pergunta (spec 002, RF10): uma requisição só, sem esperar o
     * limitador nem repetir. Quem pergunta está esperando a resposta HTTP;
     * provedor no limite vira erro na hora, e a API responde {@code 503}
     * dizendo quando tentar de novo.
     *
     * @throws com.domainknowledge.infrastructure.ai.exception.EmbeddingException
     *         do jeito que o provedor recusou
     */
    public float[] embedQuery(String query) {
        return integration.embed(List.of(query), EmbeddingPurpose.QUERY).getFirst();
    }

    /**
     * Um lote numa observação {@code dka.embedding.batch} (spec 007, RF5): no
     * trace, cada lote com a espera pelo limite dentro dele.
     */
    private List<float[]> observedBatch(int number, int batches, List<String> batch, EmbeddingPurpose purpose,
            Waits waits) throws InterruptedException {
        Observation observation = Observation.createNotStarted("dka.embedding.batch", observations)
                .contextualName("embedding batch")
                .highCardinalityKeyValue("batch", number + "/" + batches)
                .start();
        try (Observation.Scope scope = observation.openScope()) {
            Duration waited = rateLimiter.acquire(batch.size(), tokens(batch));
            if (!waited.isZero()) {
                waits.add(waited);
                log.info("Lote {}/{} esperou {} pelo limite por minuto do provedor",
                        number, batches, DurationFormat.format(waited));
            }
            return embedBatch(batch, purpose, waits);
        } catch (InterruptedException | RuntimeException e) {
            observation.error(e);
            throw e;
        } finally {
            observation.stop();
        }
    }

    private List<float[]> embedBatch(List<String> batch, EmbeddingPurpose purpose, Waits waits)
            throws InterruptedException {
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
                waits.add(e.getRetryAfter());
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

    /**
     * Esperas pelo limite por minuto numa chamada: as do limitador e as do
     * {@code 429}. Cada uma também vai pro timer
     * {@code dka.embedding.rate.limit.wait}: quanto da indexação é espera
     * (spec 007, RF5).
     */
    private static final class Waits {

        private final Timer timer;
        private int count;
        private Duration total = Duration.ZERO;

        Waits(Timer timer) {
            this.timer = timer;
        }

        void add(Duration waited) {
            count++;
            total = total.plus(waited);
            timer.record(waited);
        }
    }
}
