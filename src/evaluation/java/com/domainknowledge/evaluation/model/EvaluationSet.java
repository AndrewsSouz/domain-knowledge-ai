package com.domainknowledge.evaluation.model;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.Builder;

/** O conjunto de avaliação (spec 007, RF10), lido do YAML. */
@Builder
public record EvaluationSet(List<EvaluationQuestion> questions) {

    /** Regra das Comprehensive Rules: {@code 702.19} ou {@code 702.19b}. */
    public static final Pattern RULE_NUMBER = Pattern.compile("\\d{3}\\.\\d+[a-z]?");

    private static final Set<String> LANGUAGES = Set.of("pt", "en");

    public EvaluationSet {
        questions = questions == null ? List.of() : List.copyOf(questions);
    }

    /**
     * O que impede o conjunto de medir alguma coisa (spec 007, A9): pergunta
     * sem categoria, respondível ou continuação sem regra esperada, regra fora
     * do formato. Vazio quando o conjunto é válido.
     */
    public List<String> problems() {
        List<String> problems = new ArrayList<>();
        if (questions.isEmpty()) {
            problems.add("o conjunto não tem perguntas");
        }
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < questions.size(); i++) {
            EvaluationQuestion question = questions.get(i);
            String name = isBlank(question.id()) ? "pergunta " + (i + 1) : question.id();
            if (isBlank(question.id())) {
                problems.add(name + ": sem id");
            } else if (!ids.add(question.id())) {
                problems.add(name + ": id repetido");
            }
            if (isBlank(question.question())) {
                problems.add(name + ": sem o texto da pergunta");
            }
            if (!LANGUAGES.contains(question.language())) {
                problems.add(name + ": idioma tem que ser pt ou en");
            }
            problems.addAll(categoryProblems(name, question));
            for (String rule : question.expectedRules()) {
                if (!RULE_NUMBER.matcher(rule).matches()) {
                    problems.add(name + ": regra fora do formato 702.19 ou 702.19b: " + rule);
                }
            }
        }
        return problems;
    }

    private static List<String> categoryProblems(String name, EvaluationQuestion question) {
        QuestionCategory category = question.category();
        if (category == null) {
            return List.of(name + ": sem categoria");
        }
        List<String> problems = new ArrayList<>();
        if (category.expectsAnswer() && question.expectedRules().isEmpty()) {
            problems.add(name + ": " + category + " sem regra esperada");
        }
        if (!category.expectsAnswer() && !question.expectedRules().isEmpty()) {
            problems.add(name + ": " + category + " não tem resposta, então não tem regra esperada");
        }
        boolean followUp = category == QuestionCategory.FOLLOW_UP;
        if (followUp && isBlank(question.previousQuestion())) {
            problems.add(name + ": continuação sem a pergunta que abre a conversa");
        }
        if (!followUp && question.previousQuestion() != null) {
            problems.add(name + ": só a continuação tem pergunta anterior");
        }
        return problems;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
