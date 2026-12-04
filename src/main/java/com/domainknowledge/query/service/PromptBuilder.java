package com.domainknowledge.query.service;

import com.domainknowledge.indexing.model.SimilarChunk;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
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
 *   <li><b>mensagem do usuário</b>: a pergunta e os trechos, numerados a
 *       partir de 1, com o título do documento e as páginas.</li>
 * </ul>
 *
 * <p>Os textos ficam em {@code src/main/resources/prompts/}, versionados e
 * fora do Java. Ficam em inglês, a língua em que os modelos seguem instrução
 * com mais folga; a resposta sai na língua da pergunta (regra 4).
 */
@Component
public class PromptBuilder {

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
        String numbered = IntStream.range(0, excerpts.size())
                .mapToObj(i -> excerpt(i + 1, excerpts.get(i)))
                .collect(Collectors.joining("\n\n"));
        return user.render(Map.of("question", question, "excerpts", numbered));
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
