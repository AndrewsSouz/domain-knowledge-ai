package com.domainknowledge.query.service;

import com.domainknowledge.indexing.model.SimilarChunk;
import com.domainknowledge.indexing.service.ChunkQueryService;
import com.domainknowledge.infrastructure.ai.service.EmbeddingService;
import com.domainknowledge.infrastructure.ai.util.PortableOutputConverter;
import com.domainknowledge.query.config.QuestionProperties;
import com.domainknowledge.query.exception.UnreadableAnswerException;
import com.domainknowledge.query.model.AnswerSource;
import com.domainknowledge.query.model.LlmAnswer;
import com.domainknowledge.query.model.QuestionRequest;
import com.domainknowledge.query.model.QuestionResult;
import com.domainknowledge.shared.util.DurationFormat;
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
import org.springframework.ai.chat.metadata.Usage;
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
 *   <li>Pergunta vira embedding; o banco devolve os <i>k</i> trechos mais
 *       parecidos (RF2).</li>
 *   <li>Trecho abaixo do limiar de similaridade sai (RF3). Não sobrou nenhum:
 *       "não encontrei", <b>sem chamar o LLM</b>, que não inventa resposta e
 *       não gasta cota (RF4).</li>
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

    private final SemanticSearchService search;
    private final EmbeddingService embeddings;
    private final ChunkQueryService chunks;
    private final PromptBuilder prompts;
    private final ChatClient chatClient;
    private final QuestionProperties properties;
    private final Clock clock;

    /**
     * @throws com.domainknowledge.query.exception.InvalidSearchException se o {@code topK} está fora da faixa
     * @throws com.domainknowledge.infrastructure.ai.exception.EmbeddingException
     *         se o provedor de embedding recusou a pergunta
     * @throws com.domainknowledge.infrastructure.ai.exception.ChatException se o LLM falhou
     * @throws UnreadableAnswerException se o LLM respondeu fora do formato
     */
    public QuestionResult answer(QuestionRequest request) {
        int topK = search.resolveTopK(request.topK());
        Instant start = clock.instant();
        float[] vector = embeddings.embedQuery(request.question());
        Instant embedded = clock.instant();
        List<SimilarChunk> found = chunks.findSimilar(vector, embeddings.model(), topK);
        Instant searched = clock.instant();

        List<SimilarChunk> relevant = found.stream()
                .filter(chunk -> chunk.score() >= properties.similarityThreshold())
                .toList();
        Steps steps = Steps.builder()
                .questionLength(request.question().length())
                .relevant(relevant.size())
                .found(found)
                .embedding(Duration.between(start, embedded))
                .search(Duration.between(embedded, searched))
                .build();
        if (relevant.isEmpty()) {
            log.info("Pergunta sem trecho acima do limiar; LLM não chamado ({})", steps);
            return QuestionResult.notFound();
        }

        ResponseEntity<ChatResponse, LlmAnswer> response = ask(request.question(), relevant);
        Duration llm = Duration.between(searched, clock.instant());
        LlmAnswer answer = response.entity();
        if (answer == null || (answer.answered() && (answer.answer() == null || answer.answer().isBlank()))) {
            throw new UnreadableAnswerException("O LLM respondeu sem o texto da resposta");
        }
        String usage = usage(response.response());
        if (!answer.answered()) {
            log.info("LLM disse que os trechos não respondem ({}, LLM {}, {})",
                    steps, DurationFormat.format(llm), usage);
            return QuestionResult.notFound();
        }
        List<AnswerSource> sources = sources(answer.citations(), relevant);
        log.info("Pergunta respondida ({}, LLM {}, {}, fontes citadas: {})",
                steps, DurationFormat.format(llm), usage, sources.size());
        return QuestionResult.builder().answered(true).answer(answer.answer()).sources(sources).build();
    }

    private ResponseEntity<ChatResponse, LlmAnswer> ask(String question, List<SimilarChunk> relevant) {
        try {
            return chatClient.prompt()
                    .system(prompts.system())
                    .user(prompts.user(question, relevant))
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

    private static String usage(ChatResponse response) {
        Usage usage = response == null ? null : response.getMetadata().getUsage();
        if (usage == null) {
            return "tokens: ?";
        }
        return "tokens: %s de entrada e %s de saída".formatted(usage.getPromptTokens(), usage.getCompletionTokens());
    }

    /**
     * O que vai pro log de cada pergunta (spec 003, RNF5). O texto da pergunta
     * não entra, só o tamanho: pode ter informação interna da empresa.
     */
    @Builder
    private record Steps(int questionLength, int relevant, List<SimilarChunk> found,
            Duration embedding, Duration search) {

        @Override
        public String toString() {
            String best = found.isEmpty() ? "-" : String.format(Locale.ROOT, "%.2f", found.getFirst().score());
            return "caracteres: %d, trechos acima do limiar: %d/%d, melhor score: %s, embedding %s, busca %s"
                    .formatted(questionLength, relevant, found.size(), best,
                            DurationFormat.format(embedding), DurationFormat.format(search));
        }
    }
}
