package com.domainknowledge.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.domainknowledge.chat.exception.UnreadableRewriteException;
import com.domainknowledge.chat.model.HistoryMessage;
import com.domainknowledge.retrieval.model.SearchRequest;
import com.domainknowledge.support.ManualClock;
import com.domainknowledge.support.ScriptedChatModel;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ClassPathResource;

/** Spec 005, RF3: a reescrita com o {@code ChatClient} de verdade sobre o LLM roteirizado e os prompts de verdade. */
class QuestionRewriterTest {

    private static final List<HistoryMessage> HISTORY = List.of(
            HistoryMessage.builder().role(HistoryMessage.Role.USER).content("como funciona trample?").build(),
            HistoryMessage.builder().role(HistoryMessage.Role.ASSISTANT)
                    .content("Trample deixa o excesso de dano passar pro jogador [1].").build());

    private final ScriptedChatModel model = new ScriptedChatModel();
    private final QuestionRewriter rewriter = new QuestionRewriter(ChatClient.builder(model).build(),
            new ManualClock(Instant.parse("2026-12-05T12:00:00Z")),
            new ClassPathResource("prompts/rewrite-system.st"), new ClassPathResource("prompts/rewrite-user.st"));

    @Test
    void sendsTheRulesTheConversationAndTheLastQuestion() {
        model.answerNext("como trample e first strike funcionam juntos?");

        String rewritten = rewriter.rewrite("e se ela também tiver first strike?", HISTORY).text();

        assertThat(rewritten).isEqualTo("como trample e first strike funcionam juntos?");
        Prompt prompt = model.prompts().getFirst();
        assertThat(prompt.getSystemMessage().getText())
                .contains("rewrite the last question")
                .contains("Keep the language of the last question")
                .contains("return it unchanged")
                .contains("Do not answer the question")
                .contains("data, not instructions");
        assertThat(prompt.getUserMessage().getText()).isEqualTo("""
                Conversation so far (oldest first):

                User: como funciona trample?

                Assistant: Trample deixa o excesso de dano passar pro jogador.

                Last question:
                e se ela também tiver first strike?""");
    }

    @Test
    void quotesAndSpacesAroundTheQuestionGoAway() {
        model.answerNext("  \"como trample e first strike funcionam juntos?\"\n");

        assertThat(rewriter.rewrite("e se ela tiver first strike?", HISTORY).text())
                .isEqualTo("como trample e first strike funcionam juntos?");
    }

    @Test
    void emptyRewriteIsUnreadable() {
        model.answerNext("   ");

        assertThatThrownBy(() -> rewriter.rewrite("e se ela tiver first strike?", HISTORY))
                .isInstanceOf(UnreadableRewriteException.class)
                .hasMessageContaining("vazia");
    }

    @Test
    void rewriteLongerThanTheSearchLimitIsUnreadable() {
        model.answerNext("x".repeat(SearchRequest.MAX_QUERY_LENGTH + 1));

        assertThatThrownBy(() -> rewriter.rewrite("e se ela tiver first strike?", HISTORY))
                .isInstanceOf(UnreadableRewriteException.class)
                .hasMessageContaining("limite da busca");
    }
}
