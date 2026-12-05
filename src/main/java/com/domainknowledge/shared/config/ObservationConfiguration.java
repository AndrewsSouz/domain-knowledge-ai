package com.domainknowledge.shared.config;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Ajustes das observações do Micrometer (spec 007). */
@Configuration(proxyBeanMethods = false)
public class ObservationConfiguration {

    /**
     * Sem observação das tarefas agendadas ({@code tasks.scheduled.execution}):
     * o publicador do outbox roda a cada 2 s e os gauges a cada 30 s, e cada
     * execução viraria um trace vazio, dezenas por minuto escondendo os que
     * importam. A publicação de um evento tem a observação própria, no trace
     * de quem gravou o evento (ADR 0014).
     */
    @Bean
    ObservationPredicate noScheduledTaskObservations() {
        return (name, context) -> !"tasks.scheduled.execution".equals(name);
    }
}
