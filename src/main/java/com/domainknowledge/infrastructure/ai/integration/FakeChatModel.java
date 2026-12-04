package com.domainknowledge.infrastructure.ai.integration;

import java.util.List;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

/**
 * LLM fake, usado quando nenhum provedor está configurado (spec 003, RF8;
 * ADR 0006): a aplicação sobe e responde sem chave nem rede. LLM (<i>large
 * language model</i>) é o modelo que gera o texto da resposta.
 *
 * <p>Determinístico: se a mensagem traz o trecho {@code [1]}, responde
 * citando ele; senão, diz que os trechos não respondem. Testa o encanamento,
 * não a qualidade.
 *
 * <p>É um dublê do contrato da resposta estruturada: o JSON tem os campos
 * que a consulta pede ao LLM ({@code answered}, {@code answer},
 * {@code citations}). Mudou o formato lá, muda aqui.
 */
public class FakeChatModel implements ChatModel {

    public static final String ANSWER =
            "Resposta do LLM fake, sem provedor configurado: o trecho [1] é o mais parecido com a pergunta.";

    private static final String ANSWERED = """
            {"answered": true, "answer": "%s", "citations": [1]}""".formatted(ANSWER);
    private static final String NOT_ANSWERED = """
            {"answered": false, "answer": "", "citations": []}""";

    @Override
    public ChatResponse call(Prompt prompt) {
        String text = prompt.getUserMessage().getText();
        String json = text != null && text.contains("[1]") ? ANSWERED : NOT_ANSWERED;
        return new ChatResponse(List.of(new Generation(new AssistantMessage(json))));
    }
}
