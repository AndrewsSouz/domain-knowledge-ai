package com.domainknowledge.conversation.repository;

import com.domainknowledge.conversation.model.Conversation;
import com.domainknowledge.conversation.model.ConversationMessage;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

/**
 * Acesso às conversas no MongoDB (ADR 0012), com o {@link MongoTemplate}:
 * cada consulta fica escrita aqui, e todas filtram pelo id <b>e</b> pelo
 * dono. A conversa de outra pessoa nem chega a ser lida (spec 005, RF7).
 *
 * <p>Uma conversa é um documento com as mensagens dentro. O par pergunta e
 * resposta entra numa atualização só ({@code $push} com {@code $each}), que
 * o MongoDB aplica inteira ou não aplica: a conversa nunca fica com uma
 * pergunta sem resposta.
 */
@Repository
@RequiredArgsConstructor
public class ConversationRepository {

    static final String OWNER_ID = "ownerId";
    static final String LAST_ACTIVITY_AT = "lastActivityAt";
    static final String MESSAGES = "messages";
    static final String MESSAGE_COUNT = "messageCount";

    private final MongoTemplate mongo;

    /** Conversa nova, sem mensagens. */
    public Conversation create(String ownerId, Instant now) {
        // O MongoDB guarda milissegundos; truncar evita diferença ao reler.
        Instant at = now.truncatedTo(ChronoUnit.MILLIS);
        return mongo.insert(Conversation.builder()
                .id(UUID.randomUUID())
                .ownerId(ownerId)
                .createdAt(at)
                .lastActivityAt(at)
                .messageCount(0)
                .messages(List.of())
                .build());
    }

    /** A conversa inteira, com todas as mensagens; vazio se não existe ou é de outra pessoa. */
    public Optional<Conversation> findOwned(UUID id, String ownerId) {
        return Optional.ofNullable(mongo.findOne(owned(id, ownerId), Conversation.class));
    }

    /**
     * As conversas da pessoa, a de pergunta mais recente primeiro, sem as
     * mensagens (a listagem não precisa delas, e elas são a parte grande).
     */
    public Page<Conversation> findByOwner(String ownerId, Pageable pageable) {
        Query query = new Query(Criteria.where(OWNER_ID).is(ownerId));
        long total = mongo.count(query, Conversation.class);
        query.fields().exclude(MESSAGES);
        // O id desempata, pra paginação não repetir nem pular conversa.
        query.with(Sort.by(Sort.Order.desc(LAST_ACTIVITY_AT), Sort.Order.asc("_id")))
                .skip(pageable.getOffset())
                .limit(pageable.getPageSize());
        return new PageImpl<>(mongo.find(query, Conversation.class), pageable, total);
    }

    /**
     * As últimas {@code size} mensagens, na ordem da conversa: a janela que
     * vai pro LLM (spec 005, RF5). O {@code $slice} negativo pega do fim, e o
     * MongoDB não devolve o resto.
     *
     * @return vazio se a conversa não existe ou é de outra pessoa
     */
    public Optional<List<ConversationMessage>> findLastMessages(UUID id, String ownerId, int size) {
        Query query = owned(id, ownerId);
        query.fields().include(MESSAGES).slice(MESSAGES, -size);
        Conversation found = mongo.findOne(query, Conversation.class);
        return Optional.ofNullable(found)
                .map(conversation -> conversation.messages() == null ? List.of() : conversation.messages());
    }

    /**
     * Acrescenta o par pergunta e resposta, soma as duas mensagens e marca a
     * hora da pergunta como a última atividade (a expiração conta dela).
     *
     * @return falso se a conversa não existe mais (expirou) ou é de outra pessoa
     */
    public boolean append(UUID id, String ownerId, ConversationMessage question, ConversationMessage answer,
            Instant now) {
        Update update = new Update()
                .push(MESSAGES).each(question, answer)
                .inc(MESSAGE_COUNT, 2)
                .set(LAST_ACTIVITY_AT, now.truncatedTo(ChronoUnit.MILLIS));
        return mongo.updateFirst(owned(id, ownerId), update, Conversation.class).getMatchedCount() == 1;
    }

    private static Query owned(UUID id, String ownerId) {
        return new Query(Criteria.where("_id").is(id).and(OWNER_ID).is(ownerId));
    }
}
