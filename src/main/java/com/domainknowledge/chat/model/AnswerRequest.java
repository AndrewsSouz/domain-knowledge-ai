package com.domainknowledge.chat.model;

import java.util.List;
import java.util.Objects;
import lombok.Builder;

/**
 * O que a resposta precisa (spec 003; spec 005, RF3 e RF4).
 *
 * @param question    a pergunta como a pessoa fez: é ela que vai pro prompt
 *                    da resposta
 * @param searchQuery o texto da busca dos trechos: a própria pergunta, ou a
 *                    pergunta reescrita com o histórico numa conversa
 * @param history     as últimas mensagens da conversa, da mais antiga pra
 *                    mais nova; vazio na pergunta avulsa e na primeira da
 *                    conversa
 * @param topK        quantos trechos buscar; ausente vale o padrão
 * @param kind        avulsa ou numa conversa, pra métrica das perguntas
 */
@Builder
public record AnswerRequest(String question, String searchQuery, List<HistoryMessage> history, Integer topK,
        QuestionKind kind) {

    public AnswerRequest {
        history = history == null ? List.of() : List.copyOf(history);
        Objects.requireNonNull(kind, "kind");
    }

    /** A pergunta avulsa (spec 003): busca por ela mesma, sem histórico. */
    public static AnswerRequest standalone(QuestionRequest request) {
        return AnswerRequest.builder()
                .question(request.question())
                .searchQuery(request.question())
                .topK(request.topK())
                .kind(QuestionKind.STANDALONE)
                .build();
    }
}
