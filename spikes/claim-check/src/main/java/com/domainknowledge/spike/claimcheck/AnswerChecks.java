package com.domainknowledge.spike.claimcheck;

import com.domainknowledge.spike.claimcheck.Judgement.SentenceVerdict;
import com.domainknowledge.spike.claimcheck.Judgement.Verdict;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** As conferências em código: mesma entrada, mesmo resultado, sem LLM. */
final class AnswerChecks {

    private static final Pattern CITATION = Pattern.compile("\\[(\\d+)]");
    /** Fim de frase seguido de maiúscula; "702.4b" e "[4]." não separam. */
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?\\]])\\s+(?=\\p{Lu})");

    private AnswerChecks() {
    }

    static List<String> sentences(String answer) {
        return Arrays.stream(SENTENCE_END.split(answer.strip())).filter(s -> !s.isBlank()).toList();
    }

    /** A resposta cita alguma fonte, e só fontes que existem. */
    static List<String> citationProblems(String answer, List<Excerpt> excerpts) {
        List<Integer> cited = CITATION.matcher(answer).results().map(m -> Integer.valueOf(m.group(1))).toList();
        if (cited.isEmpty()) {
            return List.of("The answer cites no excerpt.");
        }
        return cited.stream().distinct()
                .filter(number -> excerpts.stream().noneMatch(e -> e.number() == number))
                .map("The answer cites excerpt [%d], which does not exist."::formatted)
                .toList();
    }

    /**
     * O julgamento vira lista de problemas. Nem o juiz é aceito de olhos
     * fechados: frase sem veredito e citação que não está em trecho nenhum
     * também contam.
     */
    static List<String> judgementProblems(Judgement judgement, String answer, List<Excerpt> excerpts) {
        Map<Integer, SentenceVerdict> verdicts = judgement.verdicts().stream()
                .collect(Collectors.toMap(SentenceVerdict::sentence, v -> v,
                        (a, b) -> a.verdict() == Verdict.SUPPORTED ? b : a));
        List<String> sentences = sentences(answer);
        List<String> problems = new ArrayList<>();
        for (int i = 0; i < sentences.size(); i++) {
            SentenceVerdict verdict = verdicts.get(i + 1);
            String sentence = sentences.get(i);
            if (verdict == null) {
                problems.add("Not checked: \"%s\"".formatted(sentence));
            } else if (verdict.verdict() != Verdict.SUPPORTED) {
                problems.add("%s: \"%s\" (%s)".formatted(verdict.verdict(), sentence, verdict.reason()));
            } else if (!quoted(verdict.quote(), excerpts)) {
                problems.add("Quote not in the excerpts: \"%s\" (for \"%s\")".formatted(verdict.quote(), sentence));
            }
        }
        return problems;
    }

    private static boolean quoted(String quote, List<Excerpt> excerpts) {
        if (quote == null || quote.isBlank()) {
            return false;
        }
        List<String> parts = Arrays.stream(normalize(quote).split("\\.\\.\\."))
                .map(String::strip).filter(part -> !part.isEmpty()).toList();
        return !parts.isEmpty() && excerpts.stream().map(e -> normalize(e.content()))
                .anyMatch(content -> parts.stream().allMatch(content::contains));
    }

    private static String normalize(String text) {
        return text.replace('’', '\'').replace('‘', '\'').replace('“', '"').replace('”', '"')
                .replace("…", "...").replaceAll("[\\u2010-\\u2015]", "-").replaceAll("\\s+", " ")
                .strip().toLowerCase(Locale.ROOT);
    }
}
