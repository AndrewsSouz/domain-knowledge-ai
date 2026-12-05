package com.domainknowledge.infrastructure.kafka.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Liga o agendamento do publicador e da limpeza do outbox (spec 006, plan
 * §6). No desligamento, o Spring espera o ciclo em andamento
 * ({@code spring.task.scheduling.shutdown}).
 */
@Configuration
@EnableScheduling
class OutboxConfiguration {
}
