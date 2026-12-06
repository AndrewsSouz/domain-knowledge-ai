package com.domainknowledge.evaluation.service;

import com.domainknowledge.evaluation.exception.ApiCallException;
import com.domainknowledge.evaluation.integration.EvaluationClient;
import com.domainknowledge.evaluation.model.ApiAnswer;
import com.domainknowledge.evaluation.model.EvaluationQuestion;
import com.domainknowledge.evaluation.model.QuestionCategory;
import com.domainknowledge.evaluation.model.QuestionOutcome;
import com.domainknowledge.evaluation.model.RetrievedChunk;
import com.domainknowledge.evaluation.model.ReturnedSource;
import com.domainknowledge.evaluation.util.RuleMatcher;
import java.time.Duration;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

/**
 * Faz uma pergunta do conjunto à aplicação e confere o que voltou (spec 007,
 * plan §7.2).
 *
 * <p>A resposta vem da pergunta como quem usa faria (avulsa, ou a
 * continuação numa conversa aberta pela pergunta anterior). A recuperação é
 * medida à parte, pela busca sem limiar com o que a aplicação de fato buscou:
 * a pergunta, ou a reescrita na continuação. Assim o recall não depende do
 * limiar, e o efeito do limiar aparece no falso negativo.
 */
@RequiredArgsConstructor
public class QuestionEvaluator {

    /** Os trechos da busca que contam pro recall@5 e pro MRR. */
    public static final int TOP_K = 5;

    private final EvaluationClient client;

    /** Erro da API não interrompe a avaliação: a pergunta sai com o erro, fora das medidas. */
    public QuestionOutcome evaluate(EvaluationQuestion question) {
        try {
            return measure(question);
        } catch (ApiCallException e) {
            return QuestionOutcome.builder()
                    .question(question)
                    .elapsed(Duration.ZERO)
                    .error(e.getMessage())
                    .build();
        }
    }

    private QuestionOutcome measure(EvaluationQuestion question) {
        double tokensBefore;
        ApiAnswer answer;
        if (question.category() == QuestionCategory.FOLLOW_UP) {
            UUID conversation = client.createConversation();
            client.askInConversation(conversation, question.previousQuestion());
            tokensBefore = client.totalTokens();
            answer = client.askInConversation(conversation, question.question());
        } else {
            tokensBefore = client.totalTokens();
            answer = client.ask(question.question());
        }
        double tokens = client.totalTokens() - tokensBefore;

        String searched = answer.rewrittenQuestion() == null ? question.question() : answer.rewrittenQuestion();
        List<RetrievedChunk> retrieved = client.search(searched, TOP_K);
        List<String> expected = question.expectedRules();
        OptionalInt rank = expected.isEmpty()
                ? OptionalInt.empty()
                : RuleMatcher.firstRank(retrieved.stream().map(RetrievedChunk::content).toList(), expected);
        boolean cited = !expected.isEmpty() && answer.sources().stream()
                .anyMatch(source -> RuleMatcher.matchesAny(source.content(), expected));

        return QuestionOutcome.builder()
                .question(question)
                .retrievalRank(rank.isPresent() ? rank.getAsInt() : null)
                .answered(answer.answered())
                .citedExpected(cited)
                .retrieved(summarize(retrieved))
                .sources(summarize(answer.sources()))
                .rewrittenQuestion(answer.rewrittenQuestion())
                .elapsed(answer.elapsed())
                .tokens(tokens)
                .build();
    }

    private static List<ReturnedSource> summarize(List<RetrievedChunk> chunks) {
        return chunks.stream()
                .map(chunk -> ReturnedSource.builder()
                        .documentTitle(chunk.documentTitle())
                        .chunkIndex(chunk.chunkIndex())
                        .score(chunk.score())
                        .rules(RuleMatcher.rulesIn(chunk.content()))
                        .build())
                .toList();
    }
}
