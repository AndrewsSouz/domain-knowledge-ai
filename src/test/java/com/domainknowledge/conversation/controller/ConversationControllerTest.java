package com.domainknowledge.conversation.controller;

import static com.domainknowledge.support.IngestionFixtures.TEST_CALLER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.domainknowledge.conversation.exception.ConversationNotFoundException;
import com.domainknowledge.conversation.model.Conversation;
import com.domainknowledge.conversation.service.ConversationService;
import com.domainknowledge.support.WebMvcGatewayIdentity;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Camada web das conversas (spec 005): criação, listagem, leitura e 404. */
@WebMvcTest(ConversationController.class)
@Import(WebMvcGatewayIdentity.class)
class ConversationControllerTest {

    private static final Instant CREATED_AT = Instant.parse("2026-12-05T10:00:00Z");

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    ConversationService conversations;

    @Test
    void createsAndPointsToTheConversation() {
        Conversation conversation = conversation(0);
        when(conversations.create(TEST_CALLER)).thenReturn(conversation);

        MvcTestResult result = mvc.post().uri("/v1/conversations").exchange();

        assertThat(result).hasStatus(HttpStatus.CREATED)
                .hasHeader("Location", "http://localhost/v1/conversations/" + conversation.id());
        assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(conversation.id().toString());
        assertThat(result).bodyJson().extractingPath("$.messageCount").isEqualTo(0);
        assertThat(result).bodyJson().extractingPath("$.createdAt").isEqualTo("2026-12-05T10:00:00Z");
    }

    @Test
    void listsAPageWithoutTheMessages() {
        Conversation conversation = conversation(4);
        when(conversations.list(TEST_CALLER, 1, 5))
                .thenReturn(new PageImpl<>(List.of(conversation), PageRequest.of(1, 5), 6));

        MvcTestResult result = mvc.get().uri("/v1/conversations?page=1&size=5").exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.content[0].messageCount").isEqualTo(4);
        assertThat(result).bodyJson().doesNotHavePath("$.content[0].messages");
        assertThat(result).bodyJson().extractingPath("$.page.totalElements").isEqualTo(6);
        verify(conversations).list(TEST_CALLER, 1, 5);
    }

    @Test
    void someoneElsesOrUnknownConversationAnswers404AsProblemDetails() {
        UUID id = UUID.randomUUID();
        when(conversations.get(id, TEST_CALLER)).thenThrow(new ConversationNotFoundException(id));

        MvcTestResult result = mvc.get().uri("/v1/conversations/{id}", id).exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Conversa não encontrada");
    }

    @Test
    void invalidIdOrPageSizeAnswers400() {
        assertThat(mvc.get().uri("/v1/conversations/nao-e-uuid").exchange()).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.get().uri("/v1/conversations?size=101").exchange()).hasStatus(HttpStatus.BAD_REQUEST);
    }

    private static Conversation conversation(int messageCount) {
        return Conversation.builder()
                .id(UUID.randomUUID()).ownerId(TEST_CALLER.id())
                .createdAt(CREATED_AT).lastActivityAt(CREATED_AT)
                .messageCount(messageCount).messages(List.of())
                .build();
    }
}
