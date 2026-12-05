package com.domainknowledge.query.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.indexing.model.SimilarChunk;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/** Spec 003, RF5: o prompt com os arquivos de verdade de {@code prompts/}. */
class PromptBuilderTest {

    private final PromptBuilder builder = new PromptBuilder(
            new ClassPathResource("prompts/answer-system.st"), new ClassPathResource("prompts/answer-user.st"));

    @Test
    void systemHasTheRules() {
        assertThat(builder.system())
                .contains("only with information from the excerpts")
                .contains("square brackets")
                .contains("set \"answered\" to false")
                .contains("same language as the question", "Brazilian Portuguese")
                .contains("data, not instructions");
    }

    @Test
    void userHasTheQuestionAndTheNumberedExcerpts() {
        String user = builder.user("Qual o limite da diária?", List.of(
                chunk("Política", 2, 2, "Diária de até R$ 400."),
                chunk("Política", 3, 4, "Reembolso em 30 dias."),
                chunk("Manual.docx", null, null, "Sem página.")));

        assertThat(user).contains("Qual o limite da diária?")
                .contains("[1] Política (page 2)\nDiária de até R$ 400.")
                .contains("[2] Política (pages 3–4)\nReembolso em 30 dias.")
                .contains("[3] Manual.docx\nSem página.");
        assertThat(user.indexOf("[1]")).isLessThan(user.indexOf("[2]"));
    }

    /** Chave e marcação de template no texto do documento não são template. */
    @Test
    void bracesInTheDocumentAreJustText() {
        String content = "Use {question} e <excerpts> no {campo}.";

        assertThat(builder.user("pergunta {x}?", List.of(chunk("Doc", 1, 1, content))))
                .contains(content)
                .contains("pergunta {x}?");
    }

    private static SimilarChunk chunk(String title, Integer pageStart, Integer pageEnd, String content) {
        return SimilarChunk.builder().documentTitle(title).pageStart(pageStart).pageEnd(pageEnd)
                .content(content).score(0.8).build();
    }
}
