package com.domainknowledge.conversation.controller;

import com.domainknowledge.chat.model.QuestionRequest;
import com.domainknowledge.conversation.model.ConversationQuestionResult;
import com.domainknowledge.conversation.model.ConversationResponse;
import com.domainknowledge.conversation.model.ConversationSummary;
import com.domainknowledge.conversation.service.ConversationService;
import com.domainknowledge.shared.model.Caller;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Conversas (spec 005): criar à parte, listar e ler. As perguntas vão em
 * {@code /v1/conversations/{id}/questions}. Conversa de outra pessoa dá
 * {@code 404} (RF7).
 */
@RestController
@RequestMapping("/v1/conversations")
@RequiredArgsConstructor
class ConversationController {

    private final ConversationService conversations;

    /** Só cria: não chama o LLM (spec 005, decisão 8). */
    @PostMapping
    ResponseEntity<ConversationSummary> create(Caller caller) {
        ConversationSummary body = ConversationSummary.from(conversations.create(caller));
        URI location = ServletUriComponentsBuilder.fromCurrentRequestUri()
                .path("/{id}")
                .buildAndExpand(body.id())
                .toUri();
        return ResponseEntity.created(location).body(body);
    }

    /** As conversas da pessoa, a de pergunta mais recente primeiro, sem as mensagens. */
    @GetMapping
    PagedModel<ConversationSummary> list(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            Caller caller) {
        return new PagedModel<>(conversations.list(caller, page, size).map(ConversationSummary::from));
    }

    /** A conversa com todas as mensagens, em ordem. */
    @GetMapping("/{id}")
    ConversationResponse get(@PathVariable UUID id, Caller caller) {
        return ConversationResponse.from(conversations.get(id, caller));
    }

    /**
     * Pergunta na conversa (spec 005, RF2). O mesmo corpo da pergunta avulsa
     * ({@code POST /v1/questions}); a resposta traz também a pergunta
     * reescrita.
     */
    @PostMapping("/{id}/questions")
    ConversationQuestionResult ask(@PathVariable UUID id, @Valid @RequestBody QuestionRequest request,
            Caller caller) {
        return conversations.ask(id, request, caller);
    }
}
