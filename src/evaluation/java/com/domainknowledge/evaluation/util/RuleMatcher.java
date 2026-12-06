package com.domainknowledge.evaluation.util;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Diz se um trecho é de uma regra esperada (spec 007, plan §7.2).
 *
 * <p>Conta só a regra que <b>começa um parágrafo</b> do trecho, que é onde
 * ela é definida: {@code 702.19. Trample} ou {@code 702.19b The controller...}.
 * A referência no meio do texto ("See rule 702.19") não conta: o glossário e
 * outras regras citam a 702.19 sem explicá-la. A regra {@code 702.19} cobre
 * as letras dela ({@code 702.19a}, {@code 702.19b}...), e não a
 * {@code 702.190}.
 */
public final class RuleMatcher {

    /**
     * Número no começo da linha, com o ponto do título ({@code 702.19.}) ou
     * sem ele ({@code 702.19a}), seguido de espaço. Os trechos guardam cada
     * parágrafo das regras numa linha (o Tika separa por quebra de linha).
     */
    private static final Pattern PARAGRAPH_RULE =
            Pattern.compile("(?m)^[ \\t]*(\\d{3}\\.\\d+[a-z]?)\\.?(?=[ \\t]|$)");

    private RuleMatcher() {
    }

    /** As regras que começam um parágrafo do trecho, na ordem, sem repetir. */
    public static List<String> rulesIn(String content) {
        Set<String> rules = new LinkedHashSet<>();
        Matcher matcher = PARAGRAPH_RULE.matcher(content);
        while (matcher.find()) {
            rules.add(matcher.group(1));
        }
        return List.copyOf(rules);
    }

    /** O trecho define alguma das regras (ou uma letra dela)? */
    public static boolean matchesAny(String content, Collection<String> expectedRules) {
        return rulesIn(content).stream()
                .anyMatch(found -> expectedRules.stream().anyMatch(expected -> covers(expected, found)));
    }

    /**
     * Posição (de 1 em diante) do primeiro trecho que define alguma das
     * regras; vazio quando nenhum define. É o que dá o recall@k e o MRR.
     */
    public static OptionalInt firstRank(List<String> contents, Collection<String> expectedRules) {
        for (int i = 0; i < contents.size(); i++) {
            if (matchesAny(contents.get(i), expectedRules)) {
                return OptionalInt.of(i + 1);
            }
        }
        return OptionalInt.empty();
    }

    /** {@code 702.19} cobre {@code 702.19} e {@code 702.19b}; {@code 702.19b} só cobre ela mesma. */
    static boolean covers(String expected, String found) {
        return found.equals(expected)
                || found.length() == expected.length() + 1
                        && found.startsWith(expected)
                        && Character.isLetter(found.charAt(expected.length()));
    }
}
