package com.domainknowledge.spike.claimcheck;

import com.domainknowledge.spike.claimcheck.Outcome.Status;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.ai.agent.AgentRunResult;
import org.springframework.ai.agent.graph.GraphAgent;
import org.springframework.ai.agent.graph.NodeEvent.NodeStartedEvent;
import org.springframework.ai.agent.graph.NodeListener;
import org.springframework.ai.chat.model.ChatModel;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Roda o grafo com o Groq e os trechos da aplicação no ar ({@code /v1/search}).
 *
 * <ul>
 *   <li>{@code judge [vezes] [esforço]}: respostas prontas, certas e com um erro
 *       plantado, só pela conferência;</li>
 *   <li>{@code flow [esforço]}: o grafo inteiro, da resposta errada à reescrita e
 *       perguntas novas.</li>
 * </ul>
 */
final class ClaimCheckRunner {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    /** {702.4b} nas respostas prontas vira o número do trecho que tem a regra. */
    private static final Pattern RULE = Pattern.compile("\\{([\\w.]+)}");

    private record Sample(String id, String question, String right, String wrong) {
    }

    private static final String FIRST_STRIKE = "Com first strike, a criatura causa o dano de combate na primeira "
            + "etapa de dano, e as criaturas sem first strike nem double strike não causam dano nessa etapa {702.4b}. "
            + "Ao atribuir esse dano, ela precisa atribuir dano letal às criaturas bloqueadoras antes de passar o "
            + "excesso pro jogador {702.19b}. ";

    private static final List<Sample> SAMPLES = List.of(
            // A última frase da resposta errada é a da avaliação de 05/12/2026, palavra por palavra.
            new Sample("trample-first-strike", "E se a criatura com trample também tiver first strike?",
                    FIRST_STRIKE + "Na segunda etapa ela só atribui dano se tiver double strike {702.4b}.",
                    FIRST_STRIKE + "Se a criatura ainda estiver em combate, ela novamente atribui dano seguindo as "
                            + "mesmas regras de trample na segunda etapa {702.4b}."),
            new Sample("lifelink", "o que faz lifelink?",
                    "O dano causado por uma fonte com lifelink faz o controlador dela ganhar a mesma quantidade de "
                            + "vida, além dos outros resultados do dano {702.15b}.",
                    "O dano de combate causado por uma fonte com lifelink faz o controlador dela ganhar a mesma "
                            + "quantidade de vida, no lugar dos outros resultados do dano {702.15b}."),
            new Sample("deathtouch", "What does deathtouch do?",
                    "A creature with toughness greater than 0 that was dealt damage by a source with deathtouch "
                            + "is destroyed as a state-based action {702.2b}.",
                    "A creature with toughness greater than 0 that was dealt damage by a source with deathtouch "
                            + "is exiled as a state-based action {702.2b}."),
            new Sample("ward", "How does ward work?",
                    "Ward counters a spell or ability an opponent controls that targets the permanent, unless "
                            + "that player pays the ward cost {702.21a}.",
                    "Ward counters any spell or ability that targets the permanent, including its controller's "
                            + "own, unless that player pays the ward cost {702.21a}."));

    private static final List<String> NEW_QUESTIONS = List.of(
            "E se a criatura com trample também tiver first strike?",
            "o que faz lifelink?",
            "What does deathtouch do?");

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "judge";
        String key = setting("GROQ_API_KEY");
        if (mode.equals("judge")) {
            int times = args.length > 1 ? Integer.parseInt(args[1]) : 1;
            String effort = args.length > 2 ? args[2] : "low";
            judge(key, times, effort);
        } else {
            flow(key, args.length > 1 ? args[1] : "low");
        }
    }

    private static void judge(String key, int times, String effort) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        ChatModel writer = GroqModels.of(key, Draft.class, "low");
        GraphAgent<CheckState, Outcome> agent = ClaimCheckAgent
                .builder(writer, GroqModels.of(key, Judgement.class, effort), 1)
                .interceptor(GroqModels.waitForRateLimit(calls)).build();
        int caught = 0;
        int approved = 0;
        int errors = 0;
        long tokens = 0;
        for (Sample sample : SAMPLES) {
            List<Excerpt> excerpts = search(sample.question());
            for (boolean right : new boolean[] {true, false}) {
                String answer = cite(right ? sample.right() : sample.wrong(), excerpts);
                for (int i = 1; i <= times; i++) {
                    String label = "%s/%s #%d".formatted(sample.id(), right ? "certa" : "errada", i);
                    try {
                        AgentRunResult<Outcome> result =
                                agent.result(CheckState.withDraft(sample.question(), excerpts, answer));
                        tokens += result.usage().getTotalTokens();
                        boolean ok = (result.output().status() == Status.APPROVED) == right;
                        if (ok && right) {
                            approved++;
                        } else if (ok) {
                            caught++;
                        }
                        System.out.printf("%s %-32s %s%n", ok ? "OK   " : "ERROU", label, result.output().status());
                        result.output().problems().forEach(problem -> System.out.println("        " + problem));
                    } catch (RuntimeException e) {
                        errors++;
                        System.out.printf("FALHA %-32s %s%n", label, e);
                    }
                }
            }
        }
        int each = SAMPLES.size() * times;
        System.out.printf("%nJuiz com esforço %s: pegou %d/%d erradas, aprovou %d/%d certas, %d falhas, "
                + "%d tokens, %d chamadas%n", effort, caught, each, approved, each, errors, tokens, calls.get());
    }

    private static void flow(String key, String effort) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        GraphAgent<CheckState, Outcome> agent = ClaimCheckAgent
                .builder(GroqModels.of(key, Draft.class, "low"), GroqModels.of(key, Judgement.class, effort), 3)
                .interceptor(GroqModels.waitForRateLimit(calls))
                .listener(new NodeListener() {
                    @Override
                    public void onNodeStarted(NodeStartedEvent event) {
                        if (!event.node().startsWith("call-")) {
                            System.out.println("    → " + event.node());
                        }
                    }
                }).build();
        List<CheckState> states = new ArrayList<>();
        Sample known = SAMPLES.getFirst();
        List<Excerpt> excerpts = search(known.question());
        states.add(CheckState.withDraft(known.question(), excerpts, cite(known.wrong(), excerpts)));
        for (String question : NEW_QUESTIONS) {
            states.add(CheckState.of(question, search(question)));
        }
        for (CheckState state : states) {
            System.out.printf("%n%s%s%n", state.question(), state.draft() == null ? "" : " (começa com a resposta errada)");
            long start = System.nanoTime();
            AgentRunResult<Outcome> result = agent.result(state);
            Outcome outcome = result.output();
            System.out.printf("  %s em %d tentativa(s), %d tokens, %.1f s%n  %s%n", outcome.status(),
                    outcome.attempts(), result.usage().getTotalTokens(), (System.nanoTime() - start) / 1e9,
                    outcome.answer() == null ? outcome.problems() : outcome.answer());
        }
        System.out.println("\nchamadas ao LLM: " + calls.get());
    }

    private static String cite(String template, List<Excerpt> excerpts) {
        Matcher matcher = RULE.matcher(template);
        return matcher.replaceAll(match -> excerpts.stream()
                .filter(e -> e.content().contains(match.group(1) + " ")).findFirst()
                .map(e -> "[%d]".formatted(e.number()))
                .orElseThrow(() -> new IllegalStateException("A busca não trouxe a regra " + match.group(1))));
    }

    private static List<Excerpt> search(String query) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:8080/v1/search"))
                .header("Content-Type", "application/json")
                .header("X-User-Id", "spike").header("X-User-Groups", "todos")
                .POST(BodyPublishers.ofString(JSON.writeValueAsString(Map.of("query", query)))).build();
        HttpResponse<String> response = HTTP.send(request, BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("Busca devolveu " + response.statusCode() + ": " + response.body());
        }
        List<Excerpt> excerpts = new ArrayList<>();
        for (JsonNode chunk : JSON.readTree(response.body()).path("results")) {
            excerpts.add(Excerpt.builder().number(excerpts.size() + 1)
                    .title(chunk.path("documentTitle").asString()).page(chunk.path("pageStart").asInt())
                    .content(chunk.path("content").asString()).build());
        }
        return excerpts;
    }

    /** Variável de ambiente, ou o .env da raiz do repositório. */
    private static String setting(String name) throws IOException {
        String value = System.getenv(name);
        if (value != null) {
            return value;
        }
        return Files.readAllLines(Path.of(".env")).stream().filter(line -> line.startsWith(name + "="))
                .map(line -> line.substring(name.length() + 1).strip()).findFirst()
                .orElseThrow(() -> new IllegalStateException("Falta " + name));
    }
}
