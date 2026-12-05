package com.domainknowledge.infrastructure.ai.advisor;

import com.domainknowledge.infrastructure.ai.exception.ChatException;
import com.domainknowledge.infrastructure.ai.exception.ChatQuotaExhaustedException;
import com.domainknowledge.infrastructure.ai.exception.ChatRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.ChatUnavailableException;
import com.domainknowledge.infrastructure.ai.translator.ChatErrorTranslator;
import com.domainknowledge.infrastructure.ai.translator.GenericChatErrorTranslator;
import com.domainknowledge.shared.service.Sleeper;
import com.domainknowledge.shared.util.DurationFormat;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import lombok.Builder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.core.Ordered;

/**
 * Advisor do {@code ChatClient} que traduz o erro do provedor e faz a única
 * repetição (spec 003, RF7; plan §7). Advisor é o interceptor do Spring AI:
 * cada chamada do {@code ChatClient} passa por uma cadeia deles antes de
 * chegar ao modelo, e o erro do modelo sobe pela mesma cadeia. A regra de
 * negócio recebe só {@link ChatException}.
 *
 * <ul>
 *   <li>Limite por minuto com espera até {@code maxRateLimitWait}: espera e
 *       chama <b>uma</b> vez de novo. Falhou de novo, o erro sai.</li>
 *   <li>Espera maior, cota do dia, provedor fora: o erro sai na hora. Com 20
 *       perguntas por dia no plano gratuito, repetir é gastar a cota.</li>
 * </ul>
 *
 * <p>Fica logo antes do {@code ChatModelCallAdvisor} (o último, que chama o
 * modelo): a repetição refaz só a chamada ao modelo, não advisors que
 * entrarem depois (memória de conversa, guarda de conteúdo...). Sem estado:
 * um só pra todas as requisições.
 */
@Slf4j
@Builder
public class ProviderErrorAdvisor implements CallAdvisor {

    static final int ORDER = Ordered.LOWEST_PRECEDENCE - 100;

    /** Tradutores por provedor; o primeiro que reconhece o erro traduz. */
    private final List<ChatErrorTranslator> translators;
    private final GenericChatErrorTranslator fallback;
    private final Sleeper sleeper;
    private final Duration maxRateLimitWait;
    private final MeterRegistry meters;

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        try {
            return chain.nextCall(request);
        } catch (RuntimeException error) {
            ChatException translated = translate(error);
            if (!(translated instanceof ChatRateLimitedException limited)
                    || limited.getRetryAfter().compareTo(maxRateLimitWait) > 0) {
                throw refused(translated);
            }
            log.info("LLM no limite por minuto: esperando {} pra tentar uma vez de novo",
                    DurationFormat.format(limited.getRetryAfter()));
            sleep(limited.getRetryAfter(), translated);
            try {
                // A cadeia é uma pilha consumida a cada chamada: repetir pede
                // uma cópia com os advisors depois deste.
                return chain.copy(this).nextCall(request);
            } catch (RuntimeException again) {
                throw refused(translate(again));
            }
        }
    }

    /**
     * A recusa que vai virar {@code 503}, no contador
     * {@code dka.llm.provider.refusals} por motivo (spec 007, RF5).
     */
    private ChatException refused(ChatException refusal) {
        String reason = switch (refusal) {
            case ChatRateLimitedException limited -> "rate.limit";
            case ChatQuotaExhaustedException quota -> "quota";
            default -> "unavailable";
        };
        Counter.builder("dka.llm.provider.refusals")
                .description("Pedidos ao LLM recusados pelo provedor")
                .tag("reason", reason)
                .register(meters)
                .increment();
        return refusal;
    }

    private ChatException translate(RuntimeException error) {
        if (error instanceof ChatException already) {
            return already;
        }
        return translators.stream()
                .flatMap(translator -> translator.translate(error).stream())
                .findFirst()
                .orElseGet(() -> fallback.translate(error));
    }

    /**
     * A aplicação desligando acorda a espera ({@code ShutdownAwareSleeper}):
     * a pergunta termina com {@code 503}. A marca de interrupção não volta pra
     * thread, que ainda vai escrever a resposta HTTP.
     */
    private void sleep(Duration duration, ChatException limited) {
        try {
            sleeper.sleep(duration);
        } catch (InterruptedException shutdown) {
            log.info("Espera pelo limite do LLM interrompida: a aplicação está desligando");
            throw refused(new ChatUnavailableException(limited));
        }
    }

    @Override
    public String getName() {
        return "ProviderErrorAdvisor";
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
