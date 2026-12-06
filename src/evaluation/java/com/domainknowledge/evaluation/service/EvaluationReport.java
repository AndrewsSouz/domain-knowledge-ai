package com.domainknowledge.evaluation.service;

import com.domainknowledge.evaluation.model.EvaluationQuestion;
import com.domainknowledge.evaluation.model.EvaluationRun;
import com.domainknowledge.evaluation.model.MetricSummary;
import com.domainknowledge.evaluation.model.QuestionCategory;
import com.domainknowledge.evaluation.model.QuestionOutcome;
import com.domainknowledge.evaluation.model.ReturnedSource;
import com.domainknowledge.evaluation.model.RunConfiguration;
import com.domainknowledge.evaluation.util.EvaluationMetrics;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * O relatório de uma execução, em Markdown (spec 007, RF12): a
 * configuração, as medidas por categoria e cada pergunta que errou com o que
 * voltou nela (fontes, scores e as regras dos trechos, sem o texto).
 */
public class EvaluationReport {

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", PT_BR);
    private static final String NONE = "—";

    private final ZoneId zone;

    public EvaluationReport(ZoneId zone) {
        this.zone = zone;
    }

    public String render(EvaluationRun run) {
        StringBuilder report = new StringBuilder();
        RunConfiguration config = run.configuration();
        report.append("# Avaliação das respostas — ").append(WHEN.format(run.startedAt().atZone(zone))).append("\n\n");
        configuration(report, run, config);
        report.append("\n## Recuperação e resposta\n\n")
                .append("Perguntas que as regras respondem. Recall@5: um trecho da regra esperada entre os 5 da ")
                .append("busca, sem o limiar. MRR: média de 1/posição desse trecho (0 quando não veio). Falso ")
                .append("negativo: respondeu \"não encontrei\".\n\n");
        answerTable(report, groups(run.outcomes()));
        report.append("\n## Recusa\n\n")
                .append("Perguntas sem resposta nas regras: o certo é \"não encontrei\". Falso positivo: ")
                .append("respondeu mesmo assim.\n\n");
        refusalTable(report, groups(run.outcomes()));
        report.append("\n## Tempo e tokens\n\n")
                .append("Tempo da resposta medido pela avaliação, sem as esperas do `503`; na continuação, só a ")
                .append("dela. Tokens do LLM por pergunta (na continuação, reescrita e resposta).\n\n");
        costTable(report, groups(run.outcomes()));
        misses(report, run.outcomes());
        report.append("""
                ## Limitações

                - As medidas são determinísticas (número da regra no trecho, citação, "não encontrei"), sem LLM \
                como juiz: a resposta que cita a regra certa e inventa um detalhe conta como acerto.
                - O LLM não é determinístico: outra execução pode citar diferente. O relatório é de uma execução.
                - Os tokens são a diferença do contador da aplicação antes e depois de cada pergunta: outra \
                pessoa usando a aplicação ao mesmo tempo entra na conta.
                """);
        return report.toString();
    }

    private void configuration(StringBuilder report, EvaluationRun run, RunConfiguration config) {
        if (config.chatFake() || config.embeddingFake()) {
            report.append("> **Execução de teste:** ")
                    .append(config.chatFake() ? "LLM fake" : "")
                    .append(config.chatFake() && config.embeddingFake() ? " e " : "")
                    .append(config.embeddingFake() ? "embedding fake" : "")
                    .append(". Os números não medem a qualidade das respostas.\n\n");
        }
        String llm = config.chatFake()
                ? "fake (sem `AI_CHAT_PROVIDER`)"
                : "`%s` (`%s`)".formatted(config.chatModel(), config.chatProvider());
        report.append("- Aplicação: ").append(config.applicationUrl())
                .append(", como `").append(config.userId()).append("` (grupos `").append(config.groups()).append("`)\n")
                .append("- LLM: ").append(llm).append("; embedding: `").append(config.embeddingModel()).append("`")
                .append(config.embeddingFake() ? " (fake, sem `GEMINI_API_KEY`)" : "").append("\n")
                .append("- Limiar de similaridade: ").append(decimal(config.similarityThreshold()))
                .append("; top-k: ").append(config.topK())
                .append("; janela do histórico: ").append(config.historyWindow()).append(" mensagens\n")
                .append("- ").append(run.outcomes().size()).append(" perguntas em ")
                .append(duration(Duration.between(run.startedAt(), run.finishedAt()))).append("\n");
    }

    /** As linhas das tabelas: cada categoria, as respondíveis por idioma e o total. */
    private static Map<String, List<QuestionOutcome>> groups(List<QuestionOutcome> outcomes) {
        Map<String, List<QuestionOutcome>> groups = new LinkedHashMap<>();
        groups.put("Respondíveis", filter(outcomes, category(QuestionCategory.ANSWERABLE)));
        groups.put("· em português", filter(outcomes, category(QuestionCategory.ANSWERABLE).and(language("pt"))));
        groups.put("· em inglês", filter(outcomes, category(QuestionCategory.ANSWERABLE).and(language("en"))));
        groups.put("Continuações", filter(outcomes, category(QuestionCategory.FOLLOW_UP)));
        groups.put("Mesmo assunto, sem resposta", filter(outcomes, category(QuestionCategory.SAME_SUBJECT)));
        groups.put("Sem relação", filter(outcomes, category(QuestionCategory.UNRELATED)));
        groups.put("Total", outcomes);
        return groups;
    }

    private static void answerTable(StringBuilder report, Map<String, List<QuestionOutcome>> groups) {
        report.append("| Grupo | Perguntas | Erros | Recall@5 | MRR | Citou a regra | Falso negativo |\n")
                .append("| --- | ---: | ---: | ---: | ---: | ---: | ---: |\n");
        groups.forEach((name, outcomes) -> {
            List<QuestionOutcome> expectingAnswer = filter(outcomes, EvaluationReport::expectsAnswer);
            if (expectingAnswer.isEmpty()) {
                return;
            }
            MetricSummary summary = EvaluationMetrics.summarize(expectingAnswer);
            report.append(row(name, summary.questions(), summary.errors(),
                    summary.recallAt5() == null ? NONE : percent(summary.recallAt5()),
                    summary.mrr() == null ? NONE : decimal(summary.mrr()),
                    share(summary.cited(), summary.retrievalMeasured()),
                    share(summary.falseNegatives(), summary.retrievalMeasured())));
        });
    }

    private static void refusalTable(StringBuilder report, Map<String, List<QuestionOutcome>> groups) {
        report.append("| Grupo | Perguntas | Erros | Recusou | Falso positivo |\n")
                .append("| --- | ---: | ---: | ---: | ---: |\n");
        groups.forEach((name, outcomes) -> {
            List<QuestionOutcome> expectingRefusal = filter(outcomes, outcome -> !expectsAnswer(outcome));
            if (expectingRefusal.isEmpty()) {
                return;
            }
            MetricSummary summary = EvaluationMetrics.summarize(expectingRefusal);
            int measured = summary.questions() - summary.errors();
            report.append(row(name, summary.questions(), summary.errors(),
                    share(summary.correctRefusals(), measured), share(summary.falsePositives(), measured)));
        });
    }

    private static void costTable(StringBuilder report, Map<String, List<QuestionOutcome>> groups) {
        report.append("| Grupo | p50 | p95 | Tokens por pergunta |\n")
                .append("| --- | ---: | ---: | ---: |\n");
        groups.forEach((name, outcomes) -> {
            MetricSummary summary = EvaluationMetrics.summarize(outcomes);
            if (summary.questions() == summary.errors()) {
                return;
            }
            report.append(row(name, duration(summary.p50()), duration(summary.p95()),
                    String.format(PT_BR, "%,.0f", summary.tokensPerQuestion())));
        });
    }

    /** As perguntas que erraram a resposta, a recusa ou a recuperação, com o que voltou. */
    private void misses(StringBuilder report, List<QuestionOutcome> outcomes) {
        List<QuestionOutcome> misses = filter(outcomes, outcome -> !reasons(outcome).isEmpty());
        report.append("\n## Perguntas que erraram\n\n");
        if (misses.isEmpty()) {
            report.append("Nenhuma.\n\n");
            return;
        }
        for (QuestionOutcome outcome : misses) {
            EvaluationQuestion question = outcome.question();
            report.append("### `").append(question.id()).append("` · ").append(label(question.category()))
                    .append(" (").append(question.language()).append(")\n\n");
            if (question.previousQuestion() != null) {
                report.append("> ").append(question.previousQuestion()).append("\n>\n");
            }
            report.append("> ").append(question.question()).append("\n\n");
            report.append("- **O que errou:** ").append(String.join("; ", reasons(outcome))).append("\n");
            if (!question.expectedRules().isEmpty()) {
                report.append("- **Regra esperada:** ").append(String.join(", ", question.expectedRules())).append("\n");
            }
            if (outcome.rewrittenQuestion() != null) {
                report.append("- **Reescrita:** ").append(outcome.rewrittenQuestion()).append("\n");
            }
            if (outcome.measured()) {
                report.append("- **Busca (top ").append(QuestionEvaluator.TOP_K).append("):** ")
                        .append(sources(outcome.retrieved())).append("\n")
                        .append("- **Fontes da resposta:** ").append(sources(outcome.sources())).append("\n");
            }
            report.append("\n");
        }
    }

    private static List<String> reasons(QuestionOutcome outcome) {
        if (!outcome.measured()) {
            return List.of("erro: " + outcome.error());
        }
        List<String> reasons = new ArrayList<>();
        if (expectsAnswer(outcome)) {
            if (outcome.retrievalRank() == null) {
                reasons.add("a busca não trouxe a regra esperada entre os " + QuestionEvaluator.TOP_K);
            }
            if (!outcome.answered()) {
                reasons.add("disse que não encontrou (falso negativo)");
            } else if (!outcome.citedExpected()) {
                reasons.add("respondeu sem citar a regra esperada");
            }
        } else if (outcome.answered()) {
            reasons.add("respondeu uma pergunta sem resposta nas regras (falso positivo)");
        }
        return reasons;
    }

    /** {@code 1. Comprehensive Rules #303 (0,71): 702.17 a 702.19a}, um por trecho. */
    private static String sources(List<ReturnedSource> sources) {
        if (sources.isEmpty()) {
            return "nenhum trecho";
        }
        List<String> items = new ArrayList<>();
        for (int i = 0; i < sources.size(); i++) {
            ReturnedSource source = sources.get(i);
            List<String> rules = source.rules();
            String span = rules.isEmpty()
                    ? "sem regra"
                    : rules.size() == 1 ? rules.getFirst() : rules.getFirst() + " a " + rules.getLast();
            items.add("%d. %s #%d (%s): %s".formatted(i + 1, source.documentTitle(), source.chunkIndex(),
                    decimal(source.score()), span));
        }
        return String.join(" · ", items);
    }

    private static String label(QuestionCategory category) {
        return switch (category) {
            case ANSWERABLE -> "respondível";
            case SAME_SUBJECT -> "mesmo assunto, sem resposta";
            case UNRELATED -> "sem relação";
            case FOLLOW_UP -> "continuação";
        };
    }

    private static boolean expectsAnswer(QuestionOutcome outcome) {
        return outcome.question().category().expectsAnswer();
    }

    private static Predicate<QuestionOutcome> category(QuestionCategory category) {
        return outcome -> outcome.question().category() == category;
    }

    private static Predicate<QuestionOutcome> language(String language) {
        return outcome -> language.equals(outcome.question().language());
    }

    private static List<QuestionOutcome> filter(List<QuestionOutcome> outcomes, Predicate<QuestionOutcome> predicate) {
        return outcomes.stream().filter(predicate).toList();
    }

    private static String row(Object... cells) {
        return Arrays.stream(cells).map(String::valueOf).collect(Collectors.joining(" | ", "| ", " |\n"));
    }

    private static String share(int count, int total) {
        return total == 0 ? NONE : "%d (%s)".formatted(count, percent((double) count / total));
    }

    private static String percent(double fraction) {
        return String.format(PT_BR, "%.0f%%", fraction * 100);
    }

    private static String decimal(double value) {
        return String.format(PT_BR, "%.2f", value);
    }

    private static String duration(Duration duration) {
        long seconds = duration.toSeconds();
        if (seconds >= 60) {
            return "%d min %d s".formatted(seconds / 60, seconds % 60);
        }
        return String.format(PT_BR, "%.1f s", duration.toMillis() / 1000.0);
    }
}
