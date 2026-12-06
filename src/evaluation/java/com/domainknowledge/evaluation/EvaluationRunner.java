package com.domainknowledge.evaluation;

import com.domainknowledge.evaluation.exception.ApiCallException;
import com.domainknowledge.evaluation.exception.InvalidEvaluationSetException;
import com.domainknowledge.evaluation.integration.EvaluationClient;
import com.domainknowledge.evaluation.model.EvaluationQuestion;
import com.domainknowledge.evaluation.model.EvaluationRun;
import com.domainknowledge.evaluation.model.EvaluationSet;
import com.domainknowledge.evaluation.model.MetricSummary;
import com.domainknowledge.evaluation.model.QuestionOutcome;
import com.domainknowledge.evaluation.model.RunConfiguration;
import com.domainknowledge.evaluation.service.EvaluationReport;
import com.domainknowledge.evaluation.service.EvaluationSetReader;
import com.domainknowledge.evaluation.service.QuestionEvaluator;
import com.domainknowledge.evaluation.service.RunConfigurationReader;
import com.domainknowledge.evaluation.util.EvaluationMetrics;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;

/**
 * Roda a avaliação contra a aplicação no ar (spec 007, RF11 a RF13): faz
 * cada pergunta do conjunto, confere e escreve o relatório. Sobe pela task
 * {@code ./gradlew evaluate}, que passa os argumentos {@code --nome=valor}:
 *
 * <ul>
 *   <li>{@code url}, {@code user}, {@code groups}: a aplicação e quem pergunta;</li>
 *   <li>{@code application-config}, {@code env}: o {@code application.yml} e o
 *       {@code .env} que a aplicação lê, pra registrar a configuração;</li>
 *   <li>{@code output}: a pasta do relatório;</li>
 *   <li>{@code questions}: o conjunto, no classpath (padrão: o versionado).</li>
 * </ul>
 */
@Slf4j
public final class EvaluationRunner {

    private static final DateTimeFormatter FILE_NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm");

    private EvaluationRunner() {
    }

    public static void main(String[] args) {
        try {
            run(options(args));
        } catch (ApiCallException | InvalidEvaluationSetException e) {
            log.error("Avaliação interrompida: {}", e.getMessage());
            System.exit(1);
        }
    }

    private static void run(Map<String, String> options) {
        EvaluationSet set = new EvaluationSetReader()
                .read(options.getOrDefault("questions", EvaluationSetReader.DEFAULT_RESOURCE));
        RunConfiguration configuration = new RunConfigurationReader()
                .read(Path.of(required(options, "application-config")), Path.of(required(options, "env")),
                        System.getenv())
                .toBuilder()
                .applicationUrl(required(options, "url"))
                .userId(required(options, "user"))
                .groups(required(options, "groups"))
                .build();
        warnAboutFakes(configuration);

        EvaluationClient client = EvaluationClient.builder()
                .baseUrl(URI.create(configuration.applicationUrl()))
                .userId(configuration.userId())
                .groups(configuration.groups())
                .build();
        client.checkUp();
        QuestionEvaluator evaluator = new QuestionEvaluator(client);

        Instant start = Instant.now();
        List<QuestionOutcome> outcomes = new ArrayList<>();
        List<EvaluationQuestion> questions = set.questions();
        for (int i = 0; i < questions.size(); i++) {
            EvaluationQuestion question = questions.get(i);
            QuestionOutcome outcome = evaluator.evaluate(question);
            outcomes.add(outcome);
            log.info("[{}/{}] {}: {}", i + 1, questions.size(), question.id(), verdict(outcome));
        }
        EvaluationRun run = EvaluationRun.builder()
                .startedAt(start)
                .finishedAt(Instant.now())
                .configuration(configuration)
                .outcomes(outcomes)
                .build();

        ZoneId zone = ZoneId.systemDefault();
        Path report = Path.of(required(options, "output")).resolve(FILE_NAME.format(start.atZone(zone)) + ".md");
        write(report, new EvaluationReport(zone).render(run));
        MetricSummary total = EvaluationMetrics.summarize(outcomes);
        log.info("Recall@5 {}, citou a regra em {} de {}, {} falsos negativos, {} falsos positivos, {} erros",
                total.recallAt5() == null ? "—" : "%.0f%%".formatted(total.recallAt5() * 100), total.cited(), total.retrievalMeasured(), total.falseNegatives(),
                total.falsePositives(), total.errors());
        log.info("Relatório em {}", report.toAbsolutePath());
    }

    private static String verdict(QuestionOutcome outcome) {
        if (!outcome.measured()) {
            return "erro (" + outcome.error() + ")";
        }
        String rank = outcome.retrievalRank() == null ? "" : ", regra na posição " + outcome.retrievalRank();
        return (outcome.correct() ? "certa" : "errada") + (outcome.answered() ? ", respondeu" : ", não encontrou") + rank;
    }

    private static void warnAboutFakes(RunConfiguration configuration) {
        if (configuration.chatFake()) {
            log.warn("Sem AI_CHAT_PROVIDER: a aplicação responde com o LLM fake, e os números não medem a qualidade");
        }
        if (configuration.embeddingFake()) {
            log.warn("Sem GEMINI_API_KEY: a aplicação usa embeddings fake, e a busca só acha texto idêntico");
        }
    }

    private static void write(Path file, String content) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<String, String> options(String[] args) {
        Map<String, String> options = new HashMap<>();
        for (String arg : args) {
            int equals = arg.indexOf('=');
            if (!arg.startsWith("--") || equals < 0) {
                throw new IllegalArgumentException("Argumento fora do formato --nome=valor: " + arg);
            }
            options.put(arg.substring(2, equals), arg.substring(equals + 1));
        }
        return options;
    }

    private static String required(Map<String, String> options, String name) {
        String value = options.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Falta o argumento --" + name);
        }
        return value;
    }
}
