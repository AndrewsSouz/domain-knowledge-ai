package com.domainknowledge.support;

import com.domainknowledge.infrastructure.ai.integration.FakeChatModel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

/**
 * LLM roteirizado pro teste: as próximas chamadas respondem o texto ou lançam
 * a exceção que o cenário manda, uma por chamada; depois disso, responde como
 * o fake. Guarda os prompts recebidos, inclusive os que falharam.
 */
public class ScriptedChatModel implements ChatModel {

    private final FakeChatModel fake = new FakeChatModel();
    private final Queue<Object> script = new ConcurrentLinkedQueue<>();
    private final List<Prompt> prompts = Collections.synchronizedList(new ArrayList<>());

    /** As próximas chamadas respondem estes textos, na ordem. */
    public void answerNext(String... answers) {
        script.addAll(List.of(answers));
    }

    /** As próximas chamadas lançam estas exceções, na ordem. */
    public void failNext(RuntimeException... failures) {
        script.addAll(List.of(failures));
    }

    public List<Prompt> prompts() {
        return List.copyOf(prompts);
    }

    public void reset() {
        script.clear();
        prompts.clear();
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        prompts.add(prompt);
        Object next = script.poll();
        if (next instanceof RuntimeException failure) {
            throw failure;
        }
        if (next instanceof String answer) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage(answer))));
        }
        return fake.call(prompt);
    }
}
