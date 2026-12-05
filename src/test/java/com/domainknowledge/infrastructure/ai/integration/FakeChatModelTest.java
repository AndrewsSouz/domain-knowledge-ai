package com.domainknowledge.infrastructure.ai.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;

class FakeChatModelTest {

    private final FakeChatModel model = new FakeChatModel();

    @Test
    void citesTheFirstExcerptWhenThereIsOne() {
        String answer = model.call(new Prompt(new UserMessage("Pergunta?\n\n[1] Política\ntexto")))
                .getResult().getOutput().getText();

        assertThat(answer).contains("\"answered\": true", "\"citations\": [1]", FakeChatModel.ANSWER);
    }

    @Test
    void doesNotAnswerWithoutExcerpts() {
        String answer = model.call(new Prompt(new UserMessage("Pergunta sem trechos")))
                .getResult().getOutput().getText();

        assertThat(answer).contains("\"answered\": false", "\"citations\": []");
    }

    /** As instruções de sistema podem citar "[1]" como exemplo; só a mensagem conta. */
    @Test
    void looksOnlyAtTheUserMessage() {
        String answer = model.call(new Prompt(List.of(
                        new SystemMessage("Cite como [1]"), new UserMessage("Pergunta sem trechos"))))
                .getResult().getOutput().getText();

        assertThat(answer).contains("\"answered\": false");
    }

    /** Spec 005, RF3: no pedido de reescrita, devolve a pergunta como veio. */
    @Test
    void rewriteReturnsTheQuestionAsItCame() {
        String rewrite = model.call(new Prompt(new UserMessage(
                        "Conversation so far (oldest first):\n\nUser: [1] trample\n\n"
                        + FakeChatModel.REWRITE_MARKER + "e se ela tiver first strike?\n")))
                .getResult().getOutput().getText();

        assertThat(rewrite).isEqualTo("e se ela tiver first strike?");
    }
}
