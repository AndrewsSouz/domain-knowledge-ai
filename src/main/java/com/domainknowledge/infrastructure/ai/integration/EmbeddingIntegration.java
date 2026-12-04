package com.domainknowledge.infrastructure.ai.integration;

import com.domainknowledge.infrastructure.ai.model.EmbeddingPurpose;
import java.util.List;

/**
 * Provedor de embeddings (ADR 0006): o real (Gemini, ADR 0007) ou o fake
 * determinístico. A regra de negócio fala com esta interface, nunca com o
 * SDK ou a API de um fornecedor.
 *
 * <p>Uma chamada é um lote, uma ida ao provedor. Quem divide em lotes e
 * respeita o limite por minuto é o {@code EmbeddingService}; a implementação
 * só fala com o provedor e traduz o erro dele pras exceções de
 * {@code infrastructure.ai.exception}.
 */
public interface EmbeddingIntegration {

    /** Nome do modelo que gera os vetores, gravado em cada trecho (spec 002, RNF3). */
    String model();

    /**
     * Um vetor por texto, na mesma ordem. Cada vetor tem
     * {@code ai.embedding.dimensions} posições.
     */
    List<float[]> embed(List<String> texts, EmbeddingPurpose purpose);
}
