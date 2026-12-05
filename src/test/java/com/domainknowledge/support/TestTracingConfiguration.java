package com.domainknowledge.support;

import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Spans dos testes de integração guardados em memória, pra conferir o trace
 * sem coletor (spec 007, A5). O Boot entrega todo {@code SpanExporter} do
 * contexto ao processador de spans. Fica em todos os testes de integração
 * pelo mesmo motivo dos dublês de IA: um bean numa classe só criaria outro
 * contexto, com outros containers.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestTracingConfiguration {

    @Bean
    InMemorySpanExporter inMemorySpanExporter() {
        return InMemorySpanExporter.create();
    }
}
