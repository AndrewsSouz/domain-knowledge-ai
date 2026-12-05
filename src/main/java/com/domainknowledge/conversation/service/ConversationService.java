package com.domainknowledge.conversation.service;

import com.domainknowledge.conversation.exception.ConversationNotFoundException;
import com.domainknowledge.conversation.model.Conversation;
import com.domainknowledge.conversation.repository.ConversationRepository;
import com.domainknowledge.shared.model.Caller;
import com.domainknowledge.shared.observability.LogContext;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * Conversas de uma pessoa (spec 005): criar, ler e listar. Tudo pelo dono:
 * a conversa de outra pessoa responde como uma que não existe (RF7).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConversationService {

    private final ConversationRepository conversations;
    private final Clock clock;

    /** Conversa nova, sem mensagens, da pessoa que pediu (RF1). */
    public Conversation create(Caller caller) {
        Conversation conversation = conversations.create(caller.id(), clock.instant());
        try (MDC.MDCCloseable ignored = LogContext.conversationId(conversation.id())) {
            log.info("Conversa criada");
        }
        return conversation;
    }

    /**
     * A conversa com todas as mensagens.
     *
     * @throws ConversationNotFoundException se não existe ou é de outra pessoa
     */
    public Conversation get(UUID id, Caller caller) {
        return conversations.findOwned(id, caller.id()).orElseThrow(() -> new ConversationNotFoundException(id));
    }

    /** As conversas da pessoa, a de pergunta mais recente primeiro, sem as mensagens (RF6). */
    public Page<Conversation> list(Caller caller, int page, int size) {
        return conversations.findByOwner(caller.id(), PageRequest.of(page, size));
    }
}
