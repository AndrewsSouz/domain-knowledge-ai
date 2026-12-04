package com.domainknowledge.support;

import com.domainknowledge.infrastructure.ai.integration.EmbeddingIntegration;
import com.domainknowledge.infrastructure.ai.integration.FakeEmbeddingIntegration;
import com.domainknowledge.infrastructure.ai.model.EmbeddingPurpose;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Provedor de embedding roteirizado pro teste: as próximas chamadas falham
 * com as exceções que o cenário manda, uma por chamada; depois disso,
 * responde como o fake. Guarda os lotes recebidos.
 */
public class ScriptedEmbeddingIntegration implements EmbeddingIntegration {

    private final FakeEmbeddingIntegration fake;
    private final Queue<RuntimeException> failures = new ConcurrentLinkedQueue<>();
    private final List<List<String>> calls = Collections.synchronizedList(new ArrayList<>());

    public ScriptedEmbeddingIntegration(int dimensions) {
        this.fake = new FakeEmbeddingIntegration(dimensions);
    }

    /** As próximas chamadas lançam estas exceções, na ordem. */
    public void failNext(RuntimeException... next) {
        failures.addAll(List.of(next));
    }

    /** Lotes recebidos, na ordem, inclusive os que falharam. */
    public List<List<String>> calls() {
        return List.copyOf(calls);
    }

    public void reset() {
        failures.clear();
        calls.clear();
    }

    @Override
    public String model() {
        return fake.model();
    }

    @Override
    public List<float[]> embed(List<String> texts, EmbeddingPurpose purpose) {
        calls.add(List.copyOf(texts));
        RuntimeException failure = failures.poll();
        if (failure != null) {
            throw failure;
        }
        return fake.embed(texts, purpose);
    }
}
