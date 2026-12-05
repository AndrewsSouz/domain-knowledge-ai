package com.domainknowledge.infrastructure.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.infrastructure.ai.integration.FakeChatModel;
import com.domainknowledge.support.IntegrationTest;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * A aplicação inteira sobe sem provedor de LLM: o {@code ChatModel} é o fake,
 * e o Spring AI não cria modelo de embedding nenhum (spec 003, A7 e RNF3).
 */
@IntegrationTest
class ChatProviderIntegrationTest {

    @Autowired
    ApplicationContext context;

    @Autowired
    ChatClient chatClient;

    @Test
    void chatModelIsTheFake() {
        assertThat(context.getBeansOfType(ChatModel.class).values())
                .hasAtLeastOneElementOfType(FakeChatModel.class);
    }

    /** Um modelo de embedding só: o adaptador próprio (ADR 0007). */
    @Test
    void springAiHasNoEmbeddingModel() {
        assertThat(context.getBeansOfType(EmbeddingModel.class)).isEmpty();
    }

    /**
     * O starter da OpenAI liga embedding, imagem, áudio e moderação por
     * padrão; nada dele sobe sem {@code AI_CHAT_PROVIDER=openai}.
     */
    @Test
    void openAiStarterAddsNothingWhenNotChosen() {
        List<String> openAiBeans = Arrays.stream(context.getBeanDefinitionNames())
                .filter(name -> {
                    Class<?> type = context.getType(name);
                    return type != null && type.getPackageName().startsWith("org.springframework.ai.openai");
                })
                .toList();

        assertThat(openAiBeans).isEmpty();
    }

    /** O {@code ChatClient} da aplicação chega ao fake, passando pelo advisor de erro. */
    @Test
    void chatClientAnswersWithTheFake() {
        String answer = chatClient.prompt().user("Pergunta?\n\n[1] Política\ntexto").call().content();

        assertThat(answer).contains(FakeChatModel.ANSWER);
    }
}
