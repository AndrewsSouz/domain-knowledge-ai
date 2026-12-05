package com.domainknowledge.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * Teste de integração: contexto Spring completo com Postgres, Kafka e storage
 * S3 de verdade, em containers, e o servidor HTTP numa porta aleatória (o
 * limite de upload só é testável passando pelo Tomcat de verdade).
 *
 * <p>Embedding e LLM são os dublês do {@link TestAiConfiguration}. O limite por
 * minuto do provedor vai lá pra cima: a suíte inteira indexa dezenas de
 * documentos no mesmo minuto, e o limitador é um só pro contexto; com o
 * limite real, os testes esperariam a janela de 60 s.
 *
 * <p>O publicador do outbox roda a cada 100 ms, pra o evento chegar ao Kafka
 * sem o teste esperar os 2 s do padrão.
 *
 * <p>Tracing e métricas ligados como na aplicação ({@link AutoConfigureTracing},
 * {@link AutoConfigureMetrics}): o Boot os desliga nos testes por padrão, e
 * aqui o trace id no log e o {@code /actuator/prometheus} são testados (spec
 * 007). A exportação OTLP continua desligada, como fora do perfil
 * {@code observability}; os spans vão pro exportador em memória do
 * {@link TestTracingConfiguration}, a cada 100 ms em vez dos 5 s do padrão,
 * e os gauges contados no banco se atualizam a cada 500 ms.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "ai.embedding.requests-per-minute=1000000",
        "ai.embedding.tokens-per-minute=1000000000",
        "outbox.poll-interval=100ms",
        "management.opentelemetry.tracing.export.schedule-delay=100ms",
        "metrics.refresh-interval=500ms"})
@AutoConfigureTracing
@AutoConfigureMetrics
@Import({TestcontainersConfiguration.class, TestAiConfiguration.class, TestTracingConfiguration.class})
public @interface IntegrationTest {
}
