package com.domainknowledge.conversation.config;

import com.domainknowledge.conversation.model.Conversation;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.stereotype.Component;

/**
 * Índices da coleção de conversas, criados na subida (o MongoDB não tem
 * migration como o Flyway; criar um índice que já existe igual não faz nada):
 *
 * <ul>
 *   <li>{@value #OWNER_INDEX}: a listagem das conversas de uma pessoa, da
 *       mais recente pra mais antiga;</li>
 *   <li>{@value #TTL_INDEX}: a expiração (spec 005, RF9). Índice TTL
 *       (<i>time to live</i>) é um índice num campo de data que o MongoDB
 *       usa pra apagar sozinho o documento depois do prazo, contado dessa
 *       data. A tarefa que apaga passa uma vez por minuto.</li>
 * </ul>
 *
 * <p>O MongoDB recusa criar de novo um índice com o mesmo nome e outro
 * prazo. Se {@code conversation.expire-after} mudou, o prazo do índice que
 * existe é trocado com {@code collMod}, sem apagar o índice.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ConversationIndexes implements InitializingBean {

    static final String OWNER_INDEX = "owner_last_activity";
    static final String TTL_INDEX = "expire_after_last_activity";

    private static final String LAST_ACTIVITY_AT = "lastActivityAt";

    private final MongoTemplate mongo;
    private final ConversationProperties properties;

    @Override
    public void afterPropertiesSet() {
        IndexOperations indexes = mongo.indexOps(Conversation.class);
        indexes.createIndex(new Index()
                .on("ownerId", Sort.Direction.ASC)
                .on(LAST_ACTIVITY_AT, Sort.Direction.DESC)
                .named(OWNER_INDEX));

        long seconds = properties.expireAfter().toSeconds();
        Optional<Duration> current = indexes.getIndexInfo().stream()
                .filter(index -> index.getName().equals(TTL_INDEX))
                .findFirst()
                .flatMap(IndexInfo::getExpireAfter);
        if (current.isEmpty()) {
            indexes.createIndex(new Index()
                    .on(LAST_ACTIVITY_AT, Sort.Direction.ASC)
                    .named(TTL_INDEX)
                    .expire(seconds, TimeUnit.SECONDS));
        } else if (current.get().toSeconds() != seconds) {
            mongo.executeCommand(new Document("collMod", mongo.getCollectionName(Conversation.class))
                    .append("index", new Document("name", TTL_INDEX).append("expireAfterSeconds", seconds)));
            log.info("Prazo de expiração das conversas trocado de {} pra {}", current.get(), properties.expireAfter());
        }
    }
}
