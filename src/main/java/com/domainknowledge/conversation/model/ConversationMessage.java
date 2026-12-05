package com.domainknowledge.conversation.model;

import com.domainknowledge.chat.model.AnswerSource;
import java.time.Instant;
import java.util.List;
import lombok.Builder;

/**
 * Uma mensagem da conversa (spec 005): uma pergunta ou uma resposta. Os
 * campos que só valem pra um dos papéis ficam vazios no outro, e o MongoDB
 * não grava campo vazio.
 *
 * @param rewrittenQuestion na pergunta: a pergunta reescrita com o histórico,
 *                          que foi usada na busca (RF3); vazia na primeira
 *                          pergunta da conversa
 * @param answered          na resposta: falso no "não encontrei"
 * @param sources           na resposta: os trechos citados, como saíram na
 *                          resposta da API (uma cópia, não uma referência)
 */
@Builder
public record ConversationMessage(
        MessageRole role,
        String content,
        Instant createdAt,
        String rewrittenQuestion,
        Boolean answered,
        List<AnswerSource> sources) {
}
