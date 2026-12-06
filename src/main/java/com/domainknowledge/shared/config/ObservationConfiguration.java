package com.domainknowledge.shared.config;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * Observações que não viram trace nem métrica (spec 007): as que se repetem
 * dezenas de vezes por minuto sem responder nada e escondem, no Jaeger, os
 * traces que importam.
 */
@Configuration(proxyBeanMethods = false)
public class ObservationConfiguration {

    /**
     * Sem as tarefas agendadas ({@code tasks.scheduled.execution}): o
     * publicador do outbox roda a cada 2 s e os gauges a cada 30 s. A
     * publicação de um evento tem a observação própria, no trace de quem
     * gravou o evento (ADR 0014).
     */
    @Bean
    ObservationPredicate noScheduledTaskObservations() {
        return (name, context) -> !"tasks.scheduled.execution".equals(name);
    }

    /** Sem as requisições ao {@code /actuator}: o Prometheus lê as métricas a cada 15 s. */
    @Bean
    ObservationPredicate noActuatorObservations() {
        return (name, context) -> !(context instanceof ServerRequestObservationContext request
                && request.getCarrier().getRequestURI().startsWith("/actuator"));
    }

    /**
     * Sem os filtros do Spring Security ({@code spring.security.*}): três
     * spans em cada requisição, iguais em todas. Quem pediu já está no log e
     * no MDC.
     */
    @Bean
    ObservationPredicate noSpringSecurityObservations() {
        return (name, context) -> !name.startsWith("spring.security.");
    }
}
