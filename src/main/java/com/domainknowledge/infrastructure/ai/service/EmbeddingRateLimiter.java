package com.domainknowledge.infrastructure.ai.service;

import com.domainknowledge.infrastructure.ai.config.EmbeddingProperties;
import com.domainknowledge.shared.service.Sleeper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Segura os pedidos ao provedor de embedding dentro do limite por minuto
 * (spec 002, RF7; plan 002 §6.4): requisições e tokens, os dois ao mesmo
 * tempo, com os tetos de {@code ai.embedding.*} (abaixo do limite real).
 *
 * <p>Janela deslizante de 60 s: guarda o que foi gasto em cada pedido e,
 * antes do próximo, espera até que ele caiba no que sobrou do último minuto.
 * Respeitar o limite antes é melhor que estourar e esperar o {@code 429}: o
 * provedor manda esperar mais do que o necessário (~35 s, medido na T001).
 *
 * <p>Um só pra aplicação inteira: as 3 threads do consumidor do Kafka
 * dividem o mesmo limite, porque o provedor conta por projeto, não por
 * thread. A espera acontece fora do lock, então uma thread esperando não
 * trava as outras na conta.
 */
@Component
@RequiredArgsConstructor
public class EmbeddingRateLimiter {

    static final Duration WINDOW = Duration.ofMinutes(1);

    private final EmbeddingProperties properties;
    private final Clock clock;
    private final Sleeper sleeper;

    /** O que foi gasto no último minuto, do mais antigo pro mais novo. */
    private final Deque<Usage> recentUsage = new ArrayDeque<>();
    private int usedRequests;
    private int usedTokens;

    /**
     * Espera até o pedido caber no limite por minuto e já conta o gasto dele.
     *
     * <p>Um pedido maior que o limite sozinho passa quando a janela está
     * vazia: esperar mais não faria ele caber.
     *
     * @param requests requisições do pedido (no Gemini, uma por texto do lote)
     * @param tokens   tokens estimados do pedido
     * @return quanto tempo esperou ({@link Duration#ZERO} se passou direto)
     * @throws InterruptedException se a aplicação está desligando
     */
    public Duration acquire(int requests, int tokens) throws InterruptedException {
        Duration waited = Duration.ZERO;
        Duration wait;
        while (!(wait = tryAcquire(requests, tokens)).isZero()) {
            sleeper.sleep(wait);
            waited = waited.plus(wait);
        }
        return waited;
    }

    /** Conta o pedido se ele cabe agora; se não, diz quanto falta pra caber. */
    private synchronized Duration tryAcquire(int requests, int tokens) {
        Instant now = clock.instant();
        while (!recentUsage.isEmpty() && !expiresAt(recentUsage.peekFirst()).isAfter(now)) {
            Usage expired = recentUsage.removeFirst();
            usedRequests -= expired.requests();
            usedTokens -= expired.tokens();
        }
        if (recentUsage.isEmpty() || fits(usedRequests + requests, usedTokens + tokens)) {
            recentUsage.addLast(Usage.builder().at(now).requests(requests).tokens(tokens).build());
            usedRequests += requests;
            usedTokens += tokens;
            return Duration.ZERO;
        }
        // Quando cada gasto antigo sair da janela, o pedido passa a caber?
        int requestsLeft = usedRequests;
        int tokensLeft = usedTokens;
        for (Usage usage : recentUsage) {
            requestsLeft -= usage.requests();
            tokensLeft -= usage.tokens();
            if (requestsLeft == 0 || fits(requestsLeft + requests, tokensLeft + tokens)) {
                return Duration.between(now, expiresAt(usage));
            }
        }
        throw new IllegalStateException("Janela vazia sempre comporta o pedido");
    }

    private boolean fits(int requests, int tokens) {
        return requests <= properties.requestsPerMinute() && tokens <= properties.tokensPerMinute();
    }

    private static Instant expiresAt(Usage usage) {
        return usage.at().plus(WINDOW);
    }

    /** Gasto de um pedido, contado no instante em que saiu. */
    @Builder
    private record Usage(Instant at, int requests, int tokens) {
    }
}
