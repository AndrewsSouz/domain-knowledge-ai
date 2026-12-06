package com.domainknowledge.evaluation.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.evaluation.integration.EvaluationClient;
import com.domainknowledge.evaluation.model.EvaluationQuestion;
import com.domainknowledge.evaluation.model.QuestionCategory;
import com.domainknowledge.evaluation.model.QuestionOutcome;
import com.domainknowledge.evaluation.model.ReturnedSource;
import com.domainknowledge.support.FakeApplicationApi;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Uma pergunta do conjunto feita à API e conferida (spec 007, plan §7.2). */
class QuestionEvaluatorTest {

    private static final String CONVERSATION = "7d2a3c1e-0b6f-4c1e-9f86-d08a1b2c3d4e";
    private static final String GLOSSARY = "Trample\\n\\nA keyword ability. See rule 702.19, \\u201cTrample.\\u201d";
    private static final String TRAMPLE = "702.19. Trample\\n\\n702.19a Trample is a static ability.";
    private static final String FIRST_STRIKE = "702.7. First Strike\\n\\n702.7a First strike is a static ability.";

    private final FakeApplicationApi api = FakeApplicationApi.start();
    private final QuestionEvaluator evaluator = new QuestionEvaluator(EvaluationClient.builder()
            .baseUrl(api.uri())
            .userId("avaliacao")
            .groups("todos")
            .pause(duration -> { })
            .build());

    @AfterEach
    void stop() {
        api.close();
    }

    @Test
    void answerableCitingTheExpectedRule() {
        tokens(1000, 3200);
        api.reply("POST /v1/questions", 200, answer(true, null, chunk(304, TRAMPLE, 0.74)))
                .reply("POST /v1/search", 200, search(chunk(510, GLOSSARY, 0.80), chunk(303, TRAMPLE, 0.74)));

        QuestionOutcome outcome = evaluator.evaluate(question(QuestionCategory.ANSWERABLE, "702.19"));

        assertThat(outcome.measured()).isTrue();
        assertThat(outcome.answered()).isTrue();
        assertThat(outcome.citedExpected()).isTrue();
        assertThat(outcome.retrievalRank()).isEqualTo(2);
        assertThat(outcome.correct()).isTrue();
        assertThat(outcome.tokens()).isEqualTo(2200);
        assertThat(outcome.retrieved()).extracting(ReturnedSource::rules)
                .containsExactly(List.of(), List.of("702.19", "702.19a"));
        assertThat(api.received("POST /v1/search").getFirst().body()).contains("How does trample work?");
    }

    @Test
    void answeredWithoutTheExpectedRule() {
        tokens(0);
        api.reply("POST /v1/questions", 200, answer(true, null, chunk(510, GLOSSARY, 0.80)))
                .reply("POST /v1/search", 200, search(chunk(510, GLOSSARY, 0.80)));

        QuestionOutcome outcome = evaluator.evaluate(question(QuestionCategory.ANSWERABLE, "702.19"));

        assertThat(outcome.citedExpected()).isFalse();
        assertThat(outcome.retrievalRank()).isNull();
        assertThat(outcome.correct()).isFalse();
    }

    /** A continuação busca pela reescrita, e os tokens contam a partir dela. */
    @Test
    void followUpSearchesTheRewrittenQuestion() {
        tokens(1500, 4500);
        api.reply("POST /v1/conversations", 201, "{\"id\": \"" + CONVERSATION + "\"}")
                .reply("POST /v1/conversations/" + CONVERSATION + "/questions", 200, answer(true, null,
                        chunk(303, TRAMPLE, 0.75)))
                .reply("POST /v1/conversations/" + CONVERSATION + "/questions", 200, answer(true,
                        "How do trample and first strike work together?", chunk(250, FIRST_STRIKE, 0.72)))
                .reply("POST /v1/search", 200, search(chunk(303, TRAMPLE, 0.75), chunk(250, FIRST_STRIKE, 0.72)));
        EvaluationQuestion followUp = EvaluationQuestion.builder()
                .id("trample-then-first-strike")
                .category(QuestionCategory.FOLLOW_UP)
                .language("en")
                .previousQuestion("How does trample work?")
                .question("And if it also has first strike?")
                .expectedRules(List.of("702.7"))
                .build();

        QuestionOutcome outcome = evaluator.evaluate(followUp);

        assertThat(outcome.correct()).isTrue();
        assertThat(outcome.retrievalRank()).isEqualTo(2);
        assertThat(outcome.rewrittenQuestion()).isEqualTo("How do trample and first strike work together?");
        assertThat(outcome.tokens()).isEqualTo(3000);
        assertThat(api.received("POST /v1/conversations/" + CONVERSATION + "/questions"))
                .extracting(FakeApplicationApi.Received::body)
                .containsExactly("{\"question\":\"How does trample work?\"}",
                        "{\"question\":\"And if it also has first strike?\"}");
        assertThat(api.received("POST /v1/search").getFirst().body())
                .contains("How do trample and first strike work together?");
    }

    @Test
    void refusalOfAQuestionWithoutAnswer() {
        tokens(0);
        api.reply("POST /v1/questions", 200, answer(false, null))
                .reply("POST /v1/search", 200, search(chunk(510, GLOSSARY, 0.61)));

        QuestionOutcome outcome = evaluator.evaluate(question(QuestionCategory.SAME_SUBJECT));

        assertThat(outcome.correct()).isTrue();
        assertThat(outcome.retrievalRank()).isNull();
        assertThat(outcome.retrieved()).extracting(ReturnedSource::score).containsExactly(0.61);
    }

    @Test
    void apiErrorBecomesAnOutcomeWithTheError() {
        tokens(0);
        api.reply("POST /v1/questions", 502, "{\"title\": \"Resposta do LLM fora do formato\"}");

        QuestionOutcome outcome = evaluator.evaluate(question(QuestionCategory.ANSWERABLE, "702.19"));

        assertThat(outcome.measured()).isFalse();
        assertThat(outcome.correct()).isFalse();
        assertThat(outcome.error()).isEqualTo("pergunta respondeu 502: Resposta do LLM fora do formato");
    }

    private void tokens(int... totals) {
        for (int total : totals) {
            api.reply("GET /actuator/prometheus", 200,
                    "gen_ai_client_token_usage_total{gen_ai_token_type=\"total\"} " + total + ".0\n");
        }
    }

    private static EvaluationQuestion question(QuestionCategory category, String... rules) {
        return EvaluationQuestion.builder()
                .id("q")
                .category(category)
                .language("en")
                .question("How does trample work?")
                .expectedRules(List.of(rules))
                .build();
    }

    private static String chunk(int index, String content, double score) {
        return """
                {"documentTitle": "Comprehensive Rules", "chunkIndex": %d, "content": "%s", "score": %s}"""
                .formatted(index, content, score);
    }

    private static String search(String... chunks) {
        return "{\"results\": [" + String.join(",", chunks) + "]}";
    }

    private static String answer(boolean answered, String rewritten, String... sources) {
        return """
                {"answered": %s, "answer": "...", "sources": [%s], "rewrittenQuestion": %s}"""
                .formatted(answered, String.join(",", sources), rewritten == null ? "null" : "\"" + rewritten + "\"");
    }
}
