package com.domainknowledge.spike.claimcheck;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.spike.claimcheck.Outcome.Status;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

/** Os caminhos do grafo com LLMs roteirizados: sem rede, sem cota. */
class ClaimCheckAgentTest {

    private static final List<Excerpt> EXCERPTS = List.of(Excerpt.builder().number(1).title("Rules").page(1)
            .content("Creatures with first strike deal damage in the first step only.").build());
    private static final String QUOTE = "deal damage in the first step only";

    private final ScriptedModel writer = new ScriptedModel();
    private final ScriptedModel judge = new ScriptedModel();

    @Test
    void approvesASupportedAnswer() {
        writer.reply(draft("Deals damage in the first step [1]."));
        judge.reply(verdict("SUPPORTED", QUOTE));

        Outcome outcome = run(CheckState.of("q", EXCERPTS), 2);

        assertThat(outcome.status()).isEqualTo(Status.APPROVED);
        assertThat(outcome.attempts()).isEqualTo(1);
    }

    @Test
    void rewritesAContradictedAnswerWithTheProblemInThePrompt() {
        judge.reply(verdict("CONTRADICTED", QUOTE));
        writer.reply(draft("Deals damage in the first step [1]."));
        judge.reply(verdict("SUPPORTED", QUOTE));

        Outcome outcome = run(CheckState.withDraft("q", EXCERPTS, "Deals damage twice [1]."), 2);

        assertThat(outcome.status()).isEqualTo(Status.APPROVED);
        assertThat(outcome.attempts()).isEqualTo(2);
        assertThat(writer.prompts.getFirst().getContents()).contains("CONTRADICTED: \"Deals damage twice [1].\"");
    }

    @Test
    void refusesWhenTheAttemptsRunOut() {
        judge.reply(verdict("CONTRADICTED", QUOTE));

        Outcome outcome = run(CheckState.withDraft("q", EXCERPTS, "Deals damage twice [1]."), 1);

        assertThat(outcome.status()).isEqualTo(Status.REFUSED);
        assertThat(outcome.answer()).isNull();
    }

    @Test
    void catchesAnInventedCitationWithoutCallingTheJudge() {
        Outcome outcome = run(CheckState.withDraft("q", EXCERPTS, "Deals damage once [7]."), 1);

        assertThat(outcome.status()).isEqualTo(Status.REFUSED);
        assertThat(judge.prompts).isEmpty();
    }

    @Test
    void doesNotTrustAJudgeThatInventsTheQuote() {
        judge.reply(verdict("SUPPORTED", "deals damage in every step"));

        Outcome outcome = run(CheckState.withDraft("q", EXCERPTS, "Deals damage twice [1]."), 1);

        assertThat(outcome.status()).isEqualTo(Status.REFUSED);
        assertThat(outcome.problems()).singleElement().asString().startsWith("Quote not in the excerpts");
    }

    @Test
    void doesNotTrustAJudgeThatSkipsASentence() {
        judge.reply(verdict("SUPPORTED", QUOTE));

        Outcome outcome = run(CheckState.withDraft("q", EXCERPTS, "Deals damage once [1]. Then again [1]."), 1);

        assertThat(outcome.problems()).containsExactly("Not checked: \"Then again [1].\"");
    }

    @Test
    void theJudgeDoesNotSeeTheWritersConversation() {
        writer.reply(draft("Deals damage in the first step [1]."));
        judge.reply(verdict("SUPPORTED", QUOTE));

        run(CheckState.of("q", EXCERPTS), 2);

        assertThat(judge.prompts.getFirst().getInstructions())
                .noneMatch(AssistantMessage.class::isInstance)
                .hasSize(2);
    }

    private Outcome run(CheckState state, int maxAttempts) {
        return ClaimCheckAgent.builder(writer, judge, maxAttempts).build().result(state).output();
    }

    private static String draft(String answer) {
        return "{\"answered\": true, \"answer\": \"%s\"}".formatted(answer);
    }

    private static String verdict(String verdict, String quote) {
        return "{\"verdicts\": [{\"sentence\": 1, \"verdict\": \"%s\", \"quote\": \"%s\", \"reason\": \"r\"}]}"
                .formatted(verdict, quote);
    }

    private static final class ScriptedModel implements ChatModel {

        private final Deque<String> replies = new ArrayDeque<>();
        private final List<Prompt> prompts = new ArrayList<>();

        void reply(String json) {
            replies.add(json);
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            prompts.add(prompt);
            return new ChatResponse(List.of(new Generation(new AssistantMessage(replies.remove()))));
        }
    }
}
