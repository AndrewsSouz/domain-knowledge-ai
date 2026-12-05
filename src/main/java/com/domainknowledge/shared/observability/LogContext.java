package com.domainknowledge.shared.observability;

import java.util.UUID;
import org.slf4j.MDC;

/**
 * Contexto dos logs (spec 001, RNF3). O MDC é um mapa por thread que o logger põe em
 * cada linha: com o {@code documentId} nele, todas as linhas do fluxo de um
 * documento saem com {@code [id]}, dos dois lados do Kafka, sem repetir o id
 * em cada mensagem. O padrão está no {@code application.yml}
 * ({@code logging.pattern.level}).
 */
public final class LogContext {

    public static final String DOCUMENT_ID = "documentId";
    public static final String USER_ID = "userId";
    public static final String CONVERSATION_ID = "conversationId";

    private LogContext() {
    }

    /** Use com try-with-resources: o id sai do MDC no fim do bloco, mesmo com exceção. */
    public static MDC.MDCCloseable documentId(UUID documentId) {
        return MDC.putCloseable(DOCUMENT_ID, documentId.toString());
    }

    /**
     * Quem fez a requisição (spec 004, RNF2), com o mesmo uso do
     * {@link #documentId}. Os grupos não entram: podem ser muitos.
     */
    public static MDC.MDCCloseable userId(String userId) {
        return MDC.putCloseable(USER_ID, userId);
    }

    /** A conversa em que a pessoa está perguntando (spec 005, RNF5), com o mesmo uso do {@link #documentId}. */
    public static MDC.MDCCloseable conversationId(UUID conversationId) {
        return MDC.putCloseable(CONVERSATION_ID, conversationId.toString());
    }
}
