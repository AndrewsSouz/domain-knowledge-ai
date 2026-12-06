package com.domainknowledge.evaluation.model;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Categoria de uma pergunta do conjunto de avaliação (spec 007, RF10). */
public enum QuestionCategory {

    /** As regras respondem: o certo é responder citando a regra esperada. */
    @JsonProperty("answerable")
    ANSWERABLE,

    /** Mesmo assunto, sem resposta nas regras (a carta mais cara): o certo é não responder. */
    @JsonProperty("same-subject")
    SAME_SUBJECT,

    /** Sem relação com as regras (receita de bolo): o certo é não responder. */
    @JsonProperty("unrelated")
    UNRELATED,

    /** Continuação numa conversa: o certo é responder citando a regra esperada da continuação. */
    @JsonProperty("follow-up")
    FOLLOW_UP;

    /** Respondível e continuação esperam resposta; as outras, "não encontrei". */
    public boolean expectsAnswer() {
        return this == ANSWERABLE || this == FOLLOW_UP;
    }
}
