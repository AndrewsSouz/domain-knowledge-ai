package com.domainknowledge.chat.service;

import com.domainknowledge.chat.exception.UnreadableRewriteException;
import com.domainknowledge.chat.model.HistoryMessage;
import com.domainknowledge.chat.model.RewrittenQuestion;
import com.domainknowledge.chat.util.TokenUsage;
import com.domainknowledge.retrieval.model.SearchRequest;
import com.domainknowledge.shared.util.DurationFormat;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

/**
 * Reescreve a pergunta de continuação pra que ela se entenda sem a conversa
 * (spec 005, RF3), a técnica conhecida como <i>query rewriting</i>.
 *
 * <p>A busca transforma a pergunta num vetor (embedding) e não lê a
 * conversa: "e se ela também tiver first strike?" vira um vetor só de
 * "first strike", e a regra de trample nem volta. Antes de buscar, o LLM
 * troca os pronomes e as referências pelo que eles indicam no histórico
 * ("como trample e first strike funcionam juntos numa mesma criatura?"), e
 * é essa pergunta que vai pra busca. A resposta continua usando a pergunta
 * original, com o histórico no prompt.
 *
 * <p>Os textos ficam em {@code prompts/rewrite-*.st}, em inglês como os da
 * resposta; a saída é texto puro, a pergunta e nada mais. No log entra só o
 * tamanho da pergunta reescrita (spec 005, RF3; spec 003, RNF5).
 */
@Slf4j
@Service
public class QuestionRewriter {

    private final ChatClient chatClient;
    private final Clock clock;
    private final String system;
    private final PromptTemplate user;

    QuestionRewriter(ChatClient chatClient, Clock clock,
            @Value("classpath:prompts/rewrite-system.st") Resource system,
            @Value("classpath:prompts/rewrite-user.st") Resource user) {
        this.chatClient = chatClient;
        this.clock = clock;
        this.system = read(system);
        this.user = PromptTemplate.builder().resource(user).build();
    }

    /**
     * @param history as últimas mensagens, da mais antiga pra mais nova; não vazio
     * @throws UnreadableRewriteException se o LLM devolveu vazio ou longo demais
     * @throws com.domainknowledge.infrastructure.ai.exception.ChatException se o LLM falhou
     */
    public RewrittenQuestion rewrite(String question, List<HistoryMessage> history) {
        Instant start = clock.instant();
        ChatResponse response = chatClient.prompt()
                .system(system)
                .user(user.render(Map.of("history", PromptBuilder.history(history), "question", question)))
                .call()
                .chatResponse();
        Duration took = Duration.between(start, clock.instant());

        String text = clean(response == null || response.getResult() == null
                ? null : response.getResult().getOutput().getText());
        if (text.isEmpty()) {
            throw new UnreadableRewriteException("O LLM devolveu a reescrita da pergunta vazia");
        }
        if (text.length() > SearchRequest.MAX_QUERY_LENGTH) {
            throw new UnreadableRewriteException("O LLM devolveu a reescrita da pergunta com %d caracteres, mais "
                    .formatted(text.length()) + "que o limite da busca (" + SearchRequest.MAX_QUERY_LENGTH + ")");
        }
        log.info("Pergunta reescrita (caracteres: {} → {}, histórico: {} mensagens, LLM {}, {})",
                question.length(), text.length(), history.size(), DurationFormat.format(took),
                TokenUsage.describe(response));
        return RewrittenQuestion.builder().text(text).build();
    }

    /** Sem espaço nas pontas nem aspas em volta, que alguns modelos põem mesmo com a regra 6. */
    private static String clean(String text) {
        if (text == null) {
            return "";
        }
        String stripped = text.strip();
        if (stripped.length() >= 2 && stripped.startsWith("\"") && stripped.endsWith("\"")) {
            stripped = stripped.substring(1, stripped.length() - 1).strip();
        }
        return stripped;
    }

    private static String read(Resource resource) {
        try {
            return resource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Não foi possível ler o prompt " + resource, e);
        }
    }
}
