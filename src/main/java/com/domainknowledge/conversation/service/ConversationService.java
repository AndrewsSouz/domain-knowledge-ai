package com.domainknowledge.conversation.service;

import com.domainknowledge.chat.model.AnswerRequest;
import com.domainknowledge.chat.model.HistoryMessage;
import com.domainknowledge.chat.model.QuestionKind;
import com.domainknowledge.chat.model.QuestionRequest;
import com.domainknowledge.chat.model.QuestionResult;
import com.domainknowledge.chat.service.QuestionAnsweringService;
import com.domainknowledge.chat.service.QuestionRewriter;
import com.domainknowledge.conversation.config.ConversationProperties;
import com.domainknowledge.conversation.exception.ConversationNotFoundException;
import com.domainknowledge.conversation.model.Conversation;
import com.domainknowledge.conversation.model.ConversationMessage;
import com.domainknowledge.conversation.model.ConversationQuestionResult;
import com.domainknowledge.conversation.model.MessageRole;
import com.domainknowledge.conversation.repository.ConversationRepository;
import com.domainknowledge.shared.model.Caller;
import com.domainknowledge.shared.observability.LogContext;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * Conversas de uma pessoa (spec 005): criar, ler, listar e perguntar. Tudo
 * pelo dono: a conversa de outra pessoa responde como uma que não existe
 * (RF7).
 *
 * <p>A pergunta na conversa orquestra quatro coisas: lê a janela das
 * últimas mensagens no MongoDB; com histórico, pede ao {@code chat} a
 * pergunta reescrita pra busca (RF3); pede a resposta com a janela como
 * histórico (RF4); e grava o par pergunta e resposta. O {@code chat} não
 * sabe que a conversa existe: recebe o histórico como parâmetro.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConversationService {

    private final ConversationRepository conversations;
    private final QuestionRewriter rewriter;
    private final QuestionAnsweringService answering;
    private final ConversationProperties properties;
    private final Clock clock;
    private final ObservationRegistry observations;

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

    /**
     * Responde a pergunta com o histórico da conversa e grava o par (RF2 a
     * RF4). Na primeira pergunta não há reescrita: a busca usa a pergunta
     * como veio, sem chamada a mais ao LLM. O "não encontrei" também fica
     * gravado: é uma resposta da conversa, e a próxima pergunta pode se
     * referir a ela. Se a reescrita ou a resposta falhar (provedor fora,
     * limite, saída ilegível), nada é gravado (decisão 7).
     *
     * @throws ConversationNotFoundException se não existe ou é de outra pessoa
     */
    public ConversationQuestionResult ask(UUID id, QuestionRequest request, Caller caller) {
        try (MDC.MDCCloseable ignored = LogContext.conversationId(id)) {
            Instant askedAt = clock.instant();
            List<ConversationMessage> window = Observation.createNotStarted("dka.question.history", observations)
                    .contextualName("question history")
                    .observe(() -> conversations.findLastMessages(id, caller.id(), properties.historyWindow()))
                    .orElseThrow(() -> new ConversationNotFoundException(id));

            List<HistoryMessage> history = window.stream().map(ConversationService::toHistory).toList();
            String rewritten = history.isEmpty() ? null : rewrite(request.question(), history);

            QuestionResult result = answering.answer(AnswerRequest.builder()
                    .question(request.question())
                    .searchQuery(rewritten == null ? request.question() : rewritten)
                    .history(history)
                    .topK(request.topK())
                    .kind(QuestionKind.CONVERSATION)
                    .build(), caller);

            ConversationMessage question = ConversationMessage.builder()
                    .role(MessageRole.QUESTION)
                    .content(request.question())
                    .rewrittenQuestion(rewritten)
                    .createdAt(askedAt)
                    .build();
            ConversationMessage answer = ConversationMessage.builder()
                    .role(MessageRole.ANSWER)
                    .content(result.answer())
                    .answered(result.answered())
                    .sources(result.sources())
                    .createdAt(clock.instant())
                    .build();
            if (!conversations.append(id, caller.id(), question, answer, askedAt)) {
                // Expirou (ou sumiu) enquanto o LLM respondia: a resposta sai,
                // mas não há mais onde guardar.
                log.warn("Conversa não existe mais; a resposta não foi gravada");
            }
            return ConversationQuestionResult.builder()
                    .answered(result.answered())
                    .answer(result.answer())
                    .sources(result.sources())
                    .rewrittenQuestion(rewritten)
                    .build();
        }
    }

    /** A reescrita numa observação {@code dka.question.rewrite} (spec 007, RF7): a chamada a mais ao LLM. */
    private String rewrite(String question, List<HistoryMessage> history) {
        return Observation.createNotStarted("dka.question.rewrite", observations)
                .contextualName("question rewrite")
                .observe(() -> rewriter.rewrite(question, history).text());
    }

    private static HistoryMessage toHistory(ConversationMessage message) {
        return HistoryMessage.builder()
                .role(message.role() == MessageRole.QUESTION ? HistoryMessage.Role.USER : HistoryMessage.Role.ASSISTANT)
                .content(message.content())
                .build();
    }
}
