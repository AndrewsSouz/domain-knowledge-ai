package com.domainknowledge.chat.service;

import com.domainknowledge.chat.model.HistoryMessage;
import com.domainknowledge.indexing.model.SimilarChunk;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/**
 * Monta o prompt da pergunta (spec 003, RF5): o texto enviado ao LLM. Tem
 * duas partes:
 *
 * <ul>
 *   <li><b>instruções de sistema</b> (<i>system prompt</i>): como o modelo
 *       deve se comportar; responder só com os trechos, citar, dizer que não
 *       sabe;</li>
 *   <li><b>mensagem do usuário</b>: numa conversa, as mensagens anteriores
 *       (spec 005, RF4); depois a pergunta e os trechos, numerados a partir
 *       de 1, com o título do documento e as páginas.</li>
 * </ul>
 *
 * <p>Os textos ficam em {@code src/main/resources/prompts/}, versionados e
 * fora do Java. Ficam em inglês, a língua em que os modelos seguem instrução
 * com mais folga; a resposta sai na língua da pergunta (regra 4).
 */
@Component
public class PromptBuilder {

    /** Citação {@code [n]} de uma resposta, com o espaço antes dela. */
    private static final Pattern CITATION = Pattern.compile("\\s*\\[\\d+]");

    private final String system;
    private final PromptTemplate user;

    PromptBuilder(@Value("classpath:prompts/answer-system.st") Resource system,
            @Value("classpath:prompts/answer-user.st") Resource user) {
        this.system = read(system);
        this.user = PromptTemplate.builder().resource(user).build();
    }

    public String system() {
        return system;
    }

    /**
     * A mensagem do usuário. Só o arquivo é template: a pergunta e o texto
     * dos trechos entram como valores, então um {@code {} } num documento
     * não quebra nada.
     */
    public String user(String question, List<SimilarChunk> excerpts) {
        return user(question, excerpts, List.of());
    }

    /**
     * A mensagem do usuário com o histórico da conversa antes da pergunta. Sem
     * histórico, é igual à da pergunta avulsa. O histórico vai aqui, e não nas
     * instruções de sistema: é dado, como os trechos (regra 6).
     */
    public String user(String question, List<SimilarChunk> excerpts, List<HistoryMessage> history) {
        String numbered = IntStream.range(0, excerpts.size())
                .mapToObj(i -> excerpt(i + 1, excerpts.get(i)))
                .collect(Collectors.joining("\n\n"));
        return user.render(Map.of("history", history(history), "question", question, "excerpts", numbered));
    }

    /**
     * As mensagens anteriores, da mais antiga pra mais nova. As citações
     * {@code [n]} das respostas antigas saem: apontavam pros trechos daquela
     * pergunta, e aqui se confundiriam com os numerados agora.
     *
     * <p>Também monta o histórico do prompt da reescrita
     * ({@link QuestionRewriter}): as duas chamadas ao LLM veem a conversa do
     * mesmo jeito.
     */
    static String history(List<HistoryMessage> history) {
        if (history.isEmpty()) {
            return "";
        }
        return history.stream()
                .map(message -> (message.role() == HistoryMessage.Role.USER ? "User: " : "Assistant: ")
                        + CITATION.matcher(message.content()).replaceAll(""))
                .collect(Collectors.joining("\n\n", "Conversation so far (oldest first):\n\n", "\n\n"));
    }

    private static String excerpt(int number, SimilarChunk chunk) {
        return "[%d] %s%s\n%s".formatted(number, chunk.documentTitle(), pages(chunk), chunk.content());
    }

    /** DOCX não tem página: só o título. */
    private static String pages(SimilarChunk chunk) {
        if (chunk.pageStart() == null) {
            return "";
        }
        if (chunk.pageEnd() == null || chunk.pageEnd().equals(chunk.pageStart())) {
            return " (page %d)".formatted(chunk.pageStart());
        }
        return " (pages %d–%d)".formatted(chunk.pageStart(), chunk.pageEnd());
    }

    private static String read(Resource resource) {
        try {
            return resource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Não foi possível ler o prompt " + resource, e);
        }
    }
}
