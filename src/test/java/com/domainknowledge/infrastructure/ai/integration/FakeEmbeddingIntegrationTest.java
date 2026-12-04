package com.domainknowledge.infrastructure.ai.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.domainknowledge.infrastructure.ai.model.EmbeddingPurpose;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A9: mesmo texto, mesmo vetor; textos diferentes, vetores diferentes; dimensão configurada. */
class FakeEmbeddingIntegrationTest {

    private final FakeEmbeddingIntegration fake = new FakeEmbeddingIntegration(768);

    @Test
    void sameTextGivesTheSameVector() {
        float[] first = embed("Reembolso de despesas com táxi.");
        float[] second = new FakeEmbeddingIntegration(768).embed(
                List.of("Reembolso de despesas com táxi."), EmbeddingPurpose.DOCUMENT).getFirst();

        assertThat(second).containsExactly(first);
    }

    @Test
    void differentTextsGiveNearlyPerpendicularVectors() {
        float[] taxi = embed("Reembolso de despesas com táxi.");
        float[] hotel = embed("Hospedagem em hotel de categoria executiva.");

        assertThat(hotel).isNotEqualTo(taxi);
        // Aleatórios em 768 dimensões: cosseno perto de 0 (desvio ~ 1/√768 ≈ 0,036).
        assertThat(cosine(taxi, hotel)).isCloseTo(0.0, within(0.2));
    }

    @Test
    void vectorsHaveTheConfiguredDimensionAndLengthOne() {
        assertThat(embed("texto")).hasSize(768);
        assertThat(new FakeEmbeddingIntegration(16).embed(List.of("texto"), EmbeddingPurpose.DOCUMENT).getFirst())
                .hasSize(16);
        assertThat(cosine(embed("texto"), embed("texto"))).isCloseTo(1.0, within(1e-5));
        assertThat(norm(embed("texto"))).isCloseTo(1.0, within(1e-5));
    }

    @Test
    void oneVectorPerTextInTheSameOrder() {
        List<float[]> vectors = fake.embed(List.of("a", "b", "c"), EmbeddingPurpose.DOCUMENT);

        assertThat(vectors).hasSize(3);
        assertThat(vectors.get(0)).containsExactly(embed("a"));
        assertThat(vectors.get(2)).containsExactly(embed("c"));
    }

    @Test
    void queryAndDocumentWithTheSameTextGiveTheSameVector() {
        // É o que faz a busca pelo texto exato de um trecho achá-lo com score 1 (A12).
        float[] asQuery = fake.embed(List.of("texto"), EmbeddingPurpose.QUERY).getFirst();

        assertThat(asQuery).containsExactly(embed("texto"));
    }

    @Test
    void reportsTheFakeModel() {
        assertThat(fake.model()).isEqualTo("fake");
    }

    private float[] embed(String text) {
        return fake.embed(List.of(text), EmbeddingPurpose.DOCUMENT).getFirst();
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
        }
        return dot / (norm(a) * norm(b));
    }

    private static double norm(float[] vector) {
        double sum = 0;
        for (float value : vector) {
            sum += value * value;
        }
        return Math.sqrt(sum);
    }
}
