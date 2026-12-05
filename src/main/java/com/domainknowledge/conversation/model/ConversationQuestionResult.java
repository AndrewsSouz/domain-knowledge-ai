package com.domainknowledge.conversation.model;

import com.domainknowledge.chat.model.AnswerSource;
import java.util.List;
import lombok.Builder;

/**
 * Resposta de uma pergunta na conversa (spec 005, RF2 e RF3): os mesmos
 * campos da pergunta avulsa, mais a pergunta reescrita.
 *
 * @param rewrittenQuestion a pergunta que foi usada na busca, reescrita com o
 *                          histórico; {@code null} na primeira pergunta da
 *                          conversa, que busca pela pergunta como veio
 */
@Builder
public record ConversationQuestionResult(
        boolean answered,
        String answer,
        List<AnswerSource> sources,
        String rewrittenQuestion) {
}
