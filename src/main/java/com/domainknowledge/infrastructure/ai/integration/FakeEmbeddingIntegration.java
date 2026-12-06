package com.domainknowledge.infrastructure.ai.integration;

import com.domainknowledge.infrastructure.ai.model.EmbeddingPurpose;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.SplittableRandom;
import lombok.RequiredArgsConstructor;

/**
 * Embedding sem provedor (ADR 0006): a aplicação sobe e os testes rodam sem
 * chave nem rede (spec 002, RNF1 e RNF2).
 *
 * <p>O vetor sai de um gerador aleatório com semente tirada do SHA-256 do
 * texto: o mesmo texto gera sempre o mesmo vetor, e textos diferentes geram
 * vetores quase perpendiculares (similaridade de cosseno perto de 0). Não
 * tem sentido semântico nenhum: "carro" e "automóvel" ficam tão longe quanto
 * "carro" e "banana". Serve pra testar o encanamento, não a qualidade da busca.
 *
 * <p>Ignora o {@link EmbeddingPurpose}: a pergunta igual ao texto de um trecho
 * gera o mesmo vetor e acha esse trecho com score 1 (spec 002, A12).
 */
@RequiredArgsConstructor
public class FakeEmbeddingIntegration implements EmbeddingIntegration {

    public static final String MODEL_NAME = "fake";

    private final int dimensions;

    @Override
    public String model() {
        return MODEL_NAME;
    }

    @Override
    public List<float[]> embed(List<String> texts, EmbeddingPurpose purpose) {
        return texts.stream().map(this::vector).toList();
    }

    private float[] vector(String text) {
        SplittableRandom random = new SplittableRandom(seed(text));
        // Coordenadas normais (gaussianas) apontam pra qualquer direção com a
        // mesma chance: dois vetores assim ficam quase perpendiculares.
        double[] values = new double[dimensions];
        double sumOfSquares = 0;
        for (int i = 0; i < dimensions; i++) {
            values[i] = random.nextGaussian();
            sumOfSquares += values[i] * values[i];
        }
        // Normalizado (tamanho 1), como os vetores do Gemini.
        double norm = Math.sqrt(sumOfSquares);
        float[] vector = new float[dimensions];
        for (int i = 0; i < dimensions; i++) {
            vector[i] = (float) (values[i] / norm);
        }
        return vector;
    }

    private static long seed(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.wrap(hash).getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Toda JVM tem SHA-256", e);
        }
    }
}
