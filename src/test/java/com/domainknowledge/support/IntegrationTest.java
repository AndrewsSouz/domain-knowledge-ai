package com.domainknowledge.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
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
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "ai.embedding.requests-per-minute=1000000",
        "ai.embedding.tokens-per-minute=1000000000",
        "outbox.poll-interval=100ms"})
@Import({TestcontainersConfiguration.class, TestAiConfiguration.class})
public @interface IntegrationTest {
}
