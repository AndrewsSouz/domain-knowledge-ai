package com.domainknowledge.chat.model;

import java.util.Locale;

/** De onde veio a pergunta: a etiqueta {@code kind} do {@code dka.questions} (spec 007, RF5). */
public enum QuestionKind {

    /** {@code POST /v1/questions} (spec 003). */
    STANDALONE,

    /** Uma pergunta numa conversa (spec 005), inclusive a primeira. */
    CONVERSATION;

    public String tag() {
        return name().toLowerCase(Locale.ROOT);
    }
}
