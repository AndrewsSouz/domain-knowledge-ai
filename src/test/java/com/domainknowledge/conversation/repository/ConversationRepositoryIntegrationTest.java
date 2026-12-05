package com.domainknowledge.conversation.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.chat.model.AnswerSource;
import com.domainknowledge.conversation.model.Conversation;
import com.domainknowledge.conversation.model.ConversationMessage;
import com.domainknowledge.conversation.model.MessageRole;
import com.domainknowledge.support.IntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.bson.BsonBinarySubType;
import org.bson.BsonDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

/** O repositório das conversas no MongoDB de verdade (spec 005; ADR 0012). */
@IntegrationTest
class ConversationRepositoryIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00.123456Z");

    @Autowired
    ConversationRepository conversations;

    @Autowired
    MongoTemplate mongo;

    @BeforeEach
    void cleanCollection() {
        mongo.remove(new Query(), Conversation.class);
    }

    @Test
    void createsAnEmptyConversationOfItsOwner() {
        Conversation created = conversations.create("ana", NOW);

        Conversation read = conversations.findOwned(created.id(), "ana").orElseThrow();
        assertThat(read).isEqualTo(created);
        assertThat(read.createdAt()).isEqualTo(Instant.parse("2026-12-05T10:00:00.123Z"));
        assertThat(read.lastActivityAt()).isEqualTo(read.createdAt());
        assertThat(read.messageCount()).isZero();
        assertThat(read.messages()).isEmpty();
    }

    /** RF7: a conversa de outra pessoa não é lida, nem pra janela, nem pra gravar. */
    @Test
    void someoneElsesConversationIsNeverReadNorWritten() {
        Conversation ana = conversations.create("ana", NOW);

        assertThat(conversations.findOwned(ana.id(), "bia")).isEmpty();
        assertThat(conversations.findLastMessages(ana.id(), "bia", 10)).isEmpty();
        assertThat(conversations.append(ana.id(), "bia", question(1), answer(1), NOW)).isFalse();
        assertThat(conversations.findOwned(ana.id(), "ana").orElseThrow().messages()).isEmpty();
        assertThat(conversations.findOwned(UUID.randomUUID(), "ana")).isEmpty();
    }

    @Test
    void appendsEachPairInOrder() {
        Conversation created = conversations.create("ana", NOW);
        Instant later = NOW.plusSeconds(90);

        assertThat(conversations.append(created.id(), "ana", question(1), answer(1), NOW.plusSeconds(30))).isTrue();
        assertThat(conversations.append(created.id(), "ana", question(2), answer(2), later)).isTrue();

        Conversation read = conversations.findOwned(created.id(), "ana").orElseThrow();
        assertThat(read.messageCount()).isEqualTo(4);
        assertThat(read.lastActivityAt()).isEqualTo(Instant.parse("2026-12-05T10:01:30.123Z"));
        assertThat(read.messages()).extracting(ConversationMessage::content)
                .containsExactly("pergunta 1", "resposta 1", "pergunta 2", "resposta 2");
        assertThat(read.messages().get(2)).isEqualTo(question(2));
        assertThat(read.messages().get(3)).isEqualTo(answer(2));
    }

    /** RF5: só as últimas mensagens, na ordem da conversa. */
    @Test
    void readsOnlyTheLastMessages() {
        Conversation created = conversations.create("ana", NOW);
        for (int i = 1; i <= 6; i++) {
            conversations.append(created.id(), "ana", question(i), answer(i), NOW);
        }

        List<ConversationMessage> last = conversations.findLastMessages(created.id(), "ana", 10).orElseThrow();

        assertThat(last).extracting(ConversationMessage::content).containsExactly(
                "pergunta 2", "resposta 2", "pergunta 3", "resposta 3", "pergunta 4", "resposta 4",
                "pergunta 5", "resposta 5", "pergunta 6", "resposta 6");
        assertThat(conversations.findLastMessages(conversations.create("ana", NOW).id(), "ana", 10))
                .contains(List.of());
    }

    @Test
    void listsTheOwnersConversationsMostRecentFirstWithoutMessages() {
        Conversation first = conversations.create("ana", NOW);
        Conversation second = conversations.create("ana", NOW.plusSeconds(60));
        Conversation third = conversations.create("ana", NOW.plusSeconds(120));
        conversations.create("bia", NOW.plusSeconds(180));
        conversations.append(first.id(), "ana", question(1), answer(1), NOW.plusSeconds(300));

        Page<Conversation> page = conversations.findByOwner("ana", PageRequest.of(0, 2));

        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getContent()).extracting(Conversation::id).containsExactly(first.id(), third.id());
        assertThat(page.getContent().getFirst().messageCount()).isEqualTo(2);
        assertThat(page.getContent()).allSatisfy(conversation -> assertThat(conversation.messages()).isNull());
        assertThat(conversations.findByOwner("ana", PageRequest.of(1, 2)).getContent())
                .extracting(Conversation::id).containsExactly(second.id());
    }

    /** O id gravado como UUID no formato binário padrão (subtipo 4), não no antigo do driver Java. */
    @Test
    void storesTheIdAsAStandardUuid() {
        Conversation created = conversations.create("ana", NOW);

        BsonDocument raw = mongo.getCollection(mongo.getCollectionName(Conversation.class))
                .withDocumentClass(BsonDocument.class).find().first();

        assertThat(raw).isNotNull();
        assertThat(raw.getBinary("_id").getType()).isEqualTo(BsonBinarySubType.UUID_STANDARD.getValue());
        assertThat(raw.containsKey("rewrittenQuestion")).isFalse();
        assertThat(created.id()).isNotNull();
    }

    private static ConversationMessage question(int n) {
        return ConversationMessage.builder()
                .role(MessageRole.QUESTION)
                .content("pergunta " + n)
                .rewrittenQuestion(n == 1 ? null : "pergunta " + n + " reescrita")
                .createdAt(Instant.parse("2026-12-05T10:00:00.123Z"))
                .build();
    }

    private static ConversationMessage answer(int n) {
        return ConversationMessage.builder()
                .role(MessageRole.ANSWER)
                .content("resposta " + n)
                .answered(true)
                .sources(List.of(AnswerSource.builder()
                        .number(1).documentId(UUID.fromString("00000000-0000-0000-0000-00000000000" + n))
                        .documentTitle("Regras").chunkIndex(n).pageStart(1).pageEnd(2).score(0.8)
                        .content("trecho " + n).build()))
                .createdAt(Instant.parse("2026-12-05T10:00:00.124Z"))
                .build();
    }
}
