package com.domainknowledge.chat.service;

import com.domainknowledge.chat.exception.UnreadableAnswerException;
import com.domainknowledge.chat.model.AnswerRequest;
import com.domainknowledge.chat.model.AnswerSource;
import com.domainknowledge.chat.model.LlmAnswer;
import com.domainknowledge.chat.model.QuestionRequest;
import com.domainknowledge.chat.model.QuestionResult;
import com.domainknowledge.chat.util.TokenUsage;
import com.domainknowledge.indexing.model.SimilarChunk;
import com.domainknowledge.infrastructure.ai.converter.PortableOutputConverter;
import com.domainknowledge.retrieval.model.RelevantChunks;
import com.domainknowledge.retrieval.service.RetrievalService;
import com.domainknowledge.shared.model.Caller;
import com.domainknowledge.shared.util.DurationFormat;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.AdvisorParams;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ResponseEntity;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;

/**
 * Responde uma pergunta com os documentos indexados, citando as fontes
 * (spec 003). É o RAG (<i>retrieval-augmented generation</i>): primeiro
 * busca os trechos parecidos com a pergunta, depois manda ao LLM só eles, em
 * vez de esperar que o modelo saiba a resposta.
 *
 * <ol>
 *   <li>O domínio {@code retrieval} devolve os trechos relevantes: os mais
 *       parecidos com a pergunta, acima do limiar de similaridade (RF2, RF3;
 *       ADR 0010). Não sobrou nenhum: "não encontrei", <b>sem chamar o
 *       LLM</b>, que não inventa resposta e não gasta cota (RF4).</li>
 *   <li>O LLM recebe as instruções, a pergunta e os trechos numerados, e
 *       responde em formato estruturado (RF5, RF6).</li>
 *   <li>As citações viram fontes; número que não corresponde a trecho
 *       enviado é descartado (RF6).</li>
 * </ol>
 *
 * <p>Erro do provedor chega aqui já traduzido pelo advisor do
 * {@code ChatClient} ({@code ChatException}) e sobe como está.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuestionAnsweringService {

    private static final PortableOutputConverter<LlmAnswer> ANSWER_FORMAT =
            new PortableOutputConverter<>(LlmAnswer.class);

    private final RetrievalService retrieval;
    private final PromptBuilder prompts;
    private final ChatClient chatClient;
    private final Clock clock;
    private final MeterRegistry meters;

    /**
     * @throws com.domainknowledge.retrieval.exception.InvalidSearchException se o {@code topK} está fora da faixa
     * @throws com.domainknowledge.infrastructure.ai.exception.EmbeddingException
     *         se o provedor de embedding recusou a pergunta
     * @throws com.domainknowledge.infrastructure.ai.exception.ChatException se o LLM falhou
     * @throws UnreadableAnswerException se o LLM respondeu fora do formato
     */
    public QuestionResult answer(QuestionRequest request, Caller caller) {
        return answer(AnswerRequest.standalone(request), caller);
    }

    /**
     * A pergunta com o que mais a resposta precisa (spec 005): a busca usa o
     * {@code searchQuery}, e o prompt leva a pergunta como a pessoa fez e o
     * histórico da conversa.
     *
     * @throws com.domainknowledge.retrieval.exception.InvalidSearchException se o {@code topK} está fora da faixa
     * @throws com.domainknowledge.infrastructure.ai.exception.EmbeddingException
     *         se o provedor de embedding recusou a pergunta
     * @throws com.domainknowledge.infrastructure.ai.exception.ChatException se o LLM falhou
     * @throws UnreadableAnswerException se o LLM respondeu fora do formato
     */
    public QuestionResult answer(AnswerRequest request, Caller caller) {
        RelevantChunks relevant = retrieval.findRelevant(request.searchQuery(), request.topK(), caller);
        Steps steps = Steps.builder()
                .questionLength(request.question().length())
                .historySize(request.history().size())
                .retrieval(relevant)
                .build();
        if (relevant.isEmpty()) {
            log.info("Pergunta sem trecho acima do limiar; LLM não chamado ({})", steps);
            count(request, "below.threshold");
            return QuestionResult.notFound();
        }

        Instant asked = clock.instant();
        ResponseEntity<ChatResponse, LlmAnswer> response = ask(request, relevant.chunks());
        Duration llm = Duration.between(asked, clock.instant());
        LlmAnswer answer = response.entity();
        if (answer == null || (answer.answered() && (answer.answer() == null || answer.answer().isBlank()))) {
            throw new UnreadableAnswerException("O LLM respondeu sem o texto da resposta");
        }
        String usage = TokenUsage.describe(response.response());
        if (!answer.answered()) {
            log.info("LLM disse que os trechos não respondem ({}, LLM {}, {})",
                    steps, DurationFormat.format(llm), usage);
            count(request, "not.answered");
            return QuestionResult.notFound();
        }
        List<AnswerSource> sources = sources(answer.citations(), relevant.chunks());
        log.info("Pergunta respondida ({}, LLM {}, {}, fontes citadas: {})",
                steps, DurationFormat.format(llm), usage, sources.size());
        count(request, "answered");
        return QuestionResult.builder().answered(true).answer(answer.answer()).sources(sources).build();
    }

    /**
     * {@code dka.questions} por tipo e resultado (spec 007, RF5): separa o
     * "nenhum trecho passou do limiar" do "o LLM disse que os trechos não
     * respondem". Pergunta que falhou (provedor fora, limite) não conta aqui:
     * aparece no {@code http.server.requests} com o {@code 503}.
     */
    private void count(AnswerRequest request, String outcome) {
        Counter.builder("dka.questions")
                .description("Perguntas respondidas e sem resposta")
                .tag("kind", request.kind().tag())
                .tag("outcome", outcome)
                .register(meters)
                .increment();
    }

    private ResponseEntity<ChatResponse, LlmAnswer> ask(AnswerRequest request, List<SimilarChunk> relevant) {
        try {
            return chatClient.prompt()
                    .system(prompts.system())
                    .user(prompts.user(request.question(), relevant, request.history()))
                    // O schema do LlmAnswer vai pro provedor como formato da
                    // resposta; provedor que não suporta recebe o schema no
                    // texto da mensagem (plan §6.4). O conversor tira o
                    // "format" dos números, que o modo estrito do Groq recusa.
                    .advisors(AdvisorParams.ENABLE_NATIVE_STRUCTURED_OUTPUT)
                    .call()
                    .responseEntity(ANSWER_FORMAT);
        } catch (JacksonException e) {
            throw new UnreadableAnswerException("O LLM respondeu fora do formato JSON pedido", e);
        }
    }

    /**
     * Citações → fontes: só números de trechos enviados, sem repetir, na ordem
     * em que o LLM citou. O resto é descartado com aviso no log.
     */
    private static List<AnswerSource> sources(List<Integer> citations, List<SimilarChunk> sent) {
        Set<Integer> valid = new LinkedHashSet<>();
        List<Integer> discarded = new ArrayList<>();
        for (Integer number : citations == null ? List.<Integer>of() : citations) {
            if (number != null && number >= 1 && number <= sent.size()) {
                valid.add(number);
            } else {
                discarded.add(number);
            }
        }
        if (!discarded.isEmpty()) {
            log.warn("LLM citou trechos que não foram enviados: {} (enviados: {})", discarded, sent.size());
        }
        if (valid.isEmpty()) {
            log.warn("LLM respondeu sem citar nenhum trecho enviado");
        }
        return valid.stream().map(number -> source(number, sent.get(number - 1))).toList();
    }

    private static AnswerSource source(int number, SimilarChunk chunk) {
        return AnswerSource.builder()
                .number(number)
                .documentId(chunk.documentId())
                .documentTitle(chunk.documentTitle())
                .chunkIndex(chunk.chunkIndex())
                .pageStart(chunk.pageStart())
                .pageEnd(chunk.pageEnd())
                .score(chunk.score())
                .content(chunk.content())
                .build();
    }

    /**
     * O que vai pro log de cada pergunta (spec 003, RNF5). O texto da pergunta
     * não entra, só o tamanho: pode ter informação interna da empresa.
     */
    @Builder
    private record Steps(int questionLength, int historySize, RelevantChunks retrieval) {

        @Override
        public String toString() {
            String best = retrieval.bestScore() == null ? "-"
                    : String.format(Locale.ROOT, "%.2f", retrieval.bestScore());
            String history = historySize == 0 ? "" : ", histórico: %d mensagens".formatted(historySize);
            return "caracteres: %d%s, trechos acima do limiar: %d/%d, melhor score: %s, embedding %s, busca %s"
                    .formatted(questionLength, history, retrieval.chunks().size(), retrieval.found(), best,
                            DurationFormat.format(retrieval.embeddingTime()),
                            DurationFormat.format(retrieval.searchTime()));
        }
    }
}
