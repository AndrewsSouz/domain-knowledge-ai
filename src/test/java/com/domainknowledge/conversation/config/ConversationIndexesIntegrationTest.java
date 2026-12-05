package com.domainknowledge.conversation.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.conversation.model.Conversation;
import com.domainknowledge.support.IntegrationTest;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexInfo;

/** Spec 005, A8: os índices da conversa, com a expiração no prazo configurado. */
@IntegrationTest
class ConversationIndexesIntegrationTest {

    @Autowired
    MongoTemplate mongo;

    @Autowired
    ConversationProperties properties;

    @Test
    void expiresConversationsAfterTheConfiguredPeriod() {
        assertThat(properties.expireAfter()).isEqualTo(Duration.ofDays(30));
        assertThat(ttl()).contains(Duration.ofDays(30));
        assertThat(index(ConversationIndexes.OWNER_INDEX)).isPresent();
    }

    /** Prazo trocado na configuração: a subida troca o do índice que existe, sem erro. */
    @Test
    void aNewPeriodChangesTheExistingIndex() {
        ConversationProperties twoDays = ConversationProperties.builder()
                .historyWindow(properties.historyWindow()).expireAfter(Duration.ofDays(2)).build();
        try {
            new ConversationIndexes(mongo, twoDays).afterPropertiesSet();

            assertThat(ttl()).contains(Duration.ofDays(2));
        } finally {
            new ConversationIndexes(mongo, properties).afterPropertiesSet();
        }
        assertThat(ttl()).contains(Duration.ofDays(30));
    }

    private Optional<Duration> ttl() {
        return index(ConversationIndexes.TTL_INDEX).flatMap(IndexInfo::getExpireAfter);
    }

    private Optional<IndexInfo> index(String name) {
        return mongo.indexOps(Conversation.class).getIndexInfo().stream()
                .filter(index -> index.getName().equals(name))
                .findFirst();
    }
}
