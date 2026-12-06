package com.domainknowledge.evaluation.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.evaluation.model.EvaluationQuestion;
import com.domainknowledge.evaluation.model.EvaluationRun;
import com.domainknowledge.evaluation.model.QuestionCategory;
import com.domainknowledge.evaluation.model.QuestionOutcome;
import com.domainknowledge.evaluation.model.ReturnedSource;
import com.domainknowledge.evaluation.model.RunConfiguration;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

/** O relatório de uma execução (spec 007, RF12). */
class EvaluationReportTest {

    private static final ZoneId SAO_PAULO = ZoneId.of("America/Sao_Paulo");
    private static final Instant START = Instant.parse("2026-12-06T13:00:00Z");

    private static final RunConfiguration GROQ = RunConfiguration.builder()
            .applicationUrl("http://localhost:8080")
            .userId("avaliacao")
            .groups("todos")
            .chatProvider("openai")
            .chatModel("openai/gpt-oss-120b")
            .embeddingModel("gemini-embedding-2")
            .similarityThreshold(0.65)
            .topK(5)
            .historyWindow(10)
            .build();

    private final EvaluationReport report = new EvaluationReport(SAO_PAULO);

    @Test
    void headerWithTheConfiguration() {
        String markdown = report.render(run(GROQ, List.of(correct("trample"))));

        assertThat(markdown)
                .startsWith("# Avaliação das respostas — 06/12/2026 10:00\n")
                .contains("- Aplicação: http://localhost:8080, como `avaliacao` (grupos `todos`)")
                .contains("- LLM: `openai/gpt-oss-120b` (`openai`); embedding: `gemini-embedding-2`\n")
                .contains("- Limiar de similaridade: 0,65; top-k: 5; janela do histórico: 10 mensagens")
                .contains("- 1 perguntas em 12 min 30 s")
                .doesNotContain("Execução de teste");
    }

    @Test
    void fakeProvidersAreFlagged() {
        RunConfiguration fake = GROQ.toBuilder().chatProvider("none").chatModel(null).embeddingFake(true).build();

        assertThat(report.render(run(fake, List.of(correct("trample")))))
                .contains("> **Execução de teste:** LLM fake e embedding fake.")
                .contains("- LLM: fake (sem `AI_CHAT_PROVIDER`); embedding: `gemini-embedding-2` (fake, sem `GEMINI_API_KEY`)");
    }

    @Test
    void tablesPerGroup() {
        String markdown = report.render(run(GROQ, List.of(
                correct("trample"),
                correct("deathtouch", 2),
                refusal("cake", false),
                refusal("most-expensive-card", true))));

        assertThat(markdown)
                .contains("| Respondíveis | 2 | 0 | 100% | 0,75 | 2 (100%) | 0 (0%) |")
                .contains("| · em inglês | 2 | 0 | 100% | 0,75 | 2 (100%) | 0 (0%) |")
                .doesNotContain("| · em português |")
                .contains("| Mesmo assunto, sem resposta | 1 | 0 | 0 (0%) | 1 (100%) |")
                .contains("| Total | 2 | 0 | 100% | 0,75 | 2 (100%) | 0 (0%) |")
                .contains("| Total | 2 | 0 | 1 (50%) | 1 (50%) |")
                .contains("| Respondíveis | 2,0 s | 2,0 s | 3.000 |");
    }

    @Test
    void missesWithWhatCameBack() {
        QuestionOutcome miss = QuestionOutcome.builder()
                .question(question("trample-then-first-strike", QuestionCategory.FOLLOW_UP, "702.7"))
                .answered(false)
                .rewrittenQuestion("How do trample and first strike work together?")
                .retrieved(List.of(source(303, 0.75, "702.17", "702.17a", "702.19"), source(510, 0.70)))
                .elapsed(Duration.ofSeconds(2))
                .build();

        String markdown = report.render(run(GROQ, List.of(correct("trample"), miss)));

        assertThat(markdown)
                .contains("### `trample-then-first-strike` · continuação (en)")
                .contains("> How does it work?\n>\n> How does trample work?")
                .contains("- **O que errou:** a busca não trouxe a regra esperada entre os 5; "
                        + "disse que não encontrou (falso negativo)")
                .contains("- **Regra esperada:** 702.7")
                .contains("- **Reescrita:** How do trample and first strike work together?")
                .contains("- **Busca (top 5):** 1. Comprehensive Rules #303 (0,75): 702.17 a 702.19 · "
                        + "2. Comprehensive Rules #510 (0,70): sem regra")
                .contains("- **Fontes da resposta:** nenhum trecho")
                .doesNotContain("### `trample`");
    }

    @Test
    void errorsAreListedWithTheMessage() {
        QuestionOutcome error = QuestionOutcome.builder()
                .question(question("ward", QuestionCategory.ANSWERABLE, "702.21"))
                .elapsed(Duration.ZERO)
                .error("pergunta respondeu 502: Resposta do LLM fora do formato")
                .build();

        assertThat(report.render(run(GROQ, List.of(error))))
                .contains("| Respondíveis | 1 | 1 | — | — | — | — |")
                .contains("- **O que errou:** erro: pergunta respondeu 502: Resposta do LLM fora do formato")
                .doesNotContain("**Busca");
    }

    @Test
    void noMisses() {
        assertThat(report.render(run(GROQ, List.of(correct("trample")))))
                .contains("## Perguntas que erraram\n\nNenhuma.\n\n## Limitações\n");
    }

    private static EvaluationRun run(RunConfiguration configuration, List<QuestionOutcome> outcomes) {
        return EvaluationRun.builder()
                .startedAt(START)
                .finishedAt(START.plus(Duration.ofSeconds(750)))
                .configuration(configuration)
                .outcomes(outcomes)
                .build();
    }

    private static QuestionOutcome correct(String id) {
        return correct(id, 1);
    }

    private static QuestionOutcome correct(String id, int rank) {
        return QuestionOutcome.builder()
                .question(question(id, QuestionCategory.ANSWERABLE, "702.19"))
                .retrievalRank(rank)
                .answered(true)
                .citedExpected(true)
                .sources(List.of(source(303, 0.74, "702.19")))
                .elapsed(Duration.ofSeconds(2))
                .tokens(3000)
                .build();
    }

    private static QuestionOutcome refusal(String id, boolean answered) {
        return QuestionOutcome.builder()
                .question(question(id, answered ? QuestionCategory.SAME_SUBJECT : QuestionCategory.UNRELATED))
                .answered(answered)
                .elapsed(Duration.ofSeconds(1))
                .build();
    }

    private static EvaluationQuestion question(String id, QuestionCategory category, String... rules) {
        return EvaluationQuestion.builder()
                .id(id)
                .category(category)
                .language("en")
                .previousQuestion(category == QuestionCategory.FOLLOW_UP ? "How does it work?" : null)
                .question("How does trample work?")
                .expectedRules(List.of(rules))
                .build();
    }

    private static ReturnedSource source(int chunk, double score, String... rules) {
        return ReturnedSource.builder()
                .documentTitle("Comprehensive Rules")
                .chunkIndex(chunk)
                .score(score)
                .rules(List.of(rules))
                .build();
    }
}
