package com.domainknowledge.infrastructure.kafka.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Liga o agendamento do publicador e da limpeza do outbox (spec 006, plan
 * §6). No desligamento, o Spring espera o ciclo em andamento
 * ({@code spring.task.scheduling.shutdown}).
 */
@Configuration
@EnableScheduling
class OutboxConfiguration {

    /**
     * Toma o lugar do {@code LoggingProducerListener} do Boot, que loga um
     * {@code ERROR} com o evento inteiro a cada envio que falha: com o Kafka
     * fora, um a cada ciclo do publicador. Quem registra a falha é o
     * publicador ({@code attempts} e {@code last_error} na tabela, um
     * {@code INFO} na primeira e um {@code WARN} por minuto depois).
     */
    @Bean
    ProducerListener<Object, Object> outboxProducerListener() {
        return new ProducerListener<>() {
        };
    }
}
