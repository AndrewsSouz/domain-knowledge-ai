package com.domainknowledge.document.observability;

import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.model.DocumentStatusCount;
import com.domainknowledge.document.repository.DocumentRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Quantos documentos há em cada status, no gauge {@code dka.documents}
 * (spec 007, RF5; plan §1.3). A contagem vem do banco a cada
 * {@code metrics.refresh-interval}: um contador somado nas transições perderia
 * o que já existia antes da subida e erraria a cada queda.
 *
 * <p>Com o banco fora, a contagem do ciclo é pulada e o gauge fica com o
 * último valor; quem avisa do banco fora é o publicador do outbox.
 */
@Slf4j
@Component
public class DocumentStatusMetrics {

    private final DocumentRepository repository;
    private final Map<DocumentStatus, AtomicLong> counts = new EnumMap<>(DocumentStatus.class);

    public DocumentStatusMetrics(DocumentRepository repository, MeterRegistry meters) {
        this.repository = repository;
        for (DocumentStatus status : DocumentStatus.values()) {
            AtomicLong count = new AtomicLong();
            counts.put(status, count);
            Gauge.builder("dka.documents", count, AtomicLong::get)
                    .description("Documentos em cada status")
                    .tag("status", status.name())
                    .register(meters);
        }
    }

    @Scheduled(fixedDelayString = "${metrics.refresh-interval}")
    public void refresh() {
        try {
            Map<DocumentStatus, Long> byStatus = repository.countByStatus().stream()
                    .collect(Collectors.toMap(DocumentStatusCount::status, DocumentStatusCount::count));
            counts.forEach((status, count) -> count.set(byStatus.getOrDefault(status, 0L)));
        } catch (DataAccessException e) {
            log.debug("Contagem de documentos por status pulada: {}", e.getMessage());
        }
    }
}
