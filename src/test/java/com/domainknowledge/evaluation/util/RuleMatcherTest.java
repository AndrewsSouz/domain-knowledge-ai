package com.domainknowledge.evaluation.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * O trecho é da regra esperada? (spec 007, plan §7.2). Os textos são
 * recortes de trechos reais das Comprehensive Rules indexadas (versão de
 * 06/11/2026), com o formato que o Tika e o chunker deixam: um parágrafo por
 * linha, separados por linha em branco.
 */
class RuleMatcherTest {

    /** Começa no meio do 702.16p (sobreposição com o trecho anterior) e traz o título e a 702.19a. */
    private static final String TRAMPLE_CHUNK = """
            If the creature has other instances of protection from the same quality, those instances affect Auras as normal.

            702.17. Reach

            702.17a Reach is a static ability.

            702.19. Trample

            702.19a Trample is a static ability that modifies the rules for assigning an attacking creature’s combat damage. The ability has no effect when a creature with trample is blocking or is dealing noncombat damage. (See rule 510, “Combat Damage Step.”)
            """;

    /** Glossário: cita a 702.19 no meio do texto, sem defini-la. */
    private static final String GLOSSARY_CHUNK = """
            Trample

            A keyword ability that modifies how a creature assigns combat damage. See rule 702.19, “Trample.”

            Trample Over Planeswalkers

            A variant of trample that modifies how a creature assigns combat damage if it’s attacking a planeswalker. See rule 702.19, “Trample”
            """;

    /** 702.190 não é letra da 702.19. */
    private static final String SNEAK_CHUNK = """
            702.189b An ability that triggers whenever a player firebends triggers whenever a firebending ability they control resolves.

            702.190. Sneak

            702.190a Sneak is a keyword that represents a static ability that functions while the spell with sneak is on the stack.
            """;

    private static final String TRAMPLE_DAMAGE_CHUNK = """
            The ability has no effect when a creature with trample is blocking or is dealing noncombat damage. (See rule 510, “Combat Damage Step.”)

            702.19b The controller of an attacking creature with trample first assigns damage to the creature(s) blocking it.

            Example: A 2/2 creature that can block an additional creature blocks two attackers: a 1/1 with no abilities and a 3/3 with trample.
            """;

    @Test
    void rulesThatStartAParagraphInOrder() {
        assertThat(RuleMatcher.rulesIn(TRAMPLE_CHUNK)).containsExactly("702.17", "702.17a", "702.19", "702.19a");
        assertThat(RuleMatcher.rulesIn(SNEAK_CHUNK)).containsExactly("702.189b", "702.190", "702.190a");
    }

    @Test
    void ruleCoversItsLetters() {
        assertThat(RuleMatcher.matchesAny(TRAMPLE_CHUNK, List.of("702.19"))).isTrue();
        assertThat(RuleMatcher.matchesAny(TRAMPLE_DAMAGE_CHUNK, List.of("702.19"))).isTrue();
    }

    @Test
    void ruleWithLetterIsOnlyItself() {
        assertThat(RuleMatcher.matchesAny(TRAMPLE_DAMAGE_CHUNK, List.of("702.19b"))).isTrue();
        assertThat(RuleMatcher.matchesAny(TRAMPLE_CHUNK, List.of("702.19b"))).isFalse();
    }

    @Test
    void referenceInTheMiddleOfTheTextDoesNotCount() {
        assertThat(RuleMatcher.rulesIn(GLOSSARY_CHUNK)).isEmpty();
        assertThat(RuleMatcher.matchesAny(GLOSSARY_CHUNK, List.of("702.19"))).isFalse();
        assertThat(RuleMatcher.matchesAny(TRAMPLE_CHUNK, List.of("510"))).isFalse();
    }

    @Test
    void longerNumberIsAnotherRule() {
        assertThat(RuleMatcher.matchesAny(SNEAK_CHUNK, List.of("702.19"))).isFalse();
        assertThat(RuleMatcher.matchesAny(SNEAK_CHUNK, List.of("702.18"))).isFalse();
    }

    @Test
    void anyOfTheExpectedRulesCounts() {
        assertThat(RuleMatcher.matchesAny(TRAMPLE_CHUNK, List.of("702.7", "702.17"))).isTrue();
    }

    @Test
    void firstRankIsThePositionOfTheFirstMatchingChunk() {
        List<String> contents = List.of(GLOSSARY_CHUNK, SNEAK_CHUNK, TRAMPLE_DAMAGE_CHUNK, TRAMPLE_CHUNK);

        assertThat(RuleMatcher.firstRank(contents, List.of("702.19"))).hasValue(3);
        assertThat(RuleMatcher.firstRank(contents, List.of("702.7"))).isEmpty();
    }
}
