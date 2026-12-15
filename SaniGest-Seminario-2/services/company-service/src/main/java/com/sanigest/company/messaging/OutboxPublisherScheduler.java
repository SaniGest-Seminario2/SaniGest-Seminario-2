package com.sanigest.company.messaging;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Ejecuta periódicamente el publicador. Solo existe (y solo habilita scheduling) con
 * {@code company.outbox.publisher.enabled=true}. {@code fixedDelay} en el scheduler de un hilo de Spring evita
 * rondas solapadas en la misma instancia; cada ronda solo encola trabajo y vuelve de inmediato.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "company.outbox.publisher", name = "enabled", havingValue = "true", matchIfMissing = true)
public class OutboxPublisherScheduler {

    private final OutboxPublisher publisher;

    public OutboxPublisherScheduler(OutboxPublisher publisher) {
        this.publisher = publisher;
    }

    @Scheduled(
        fixedDelayString = "${company.outbox.publisher.poll-interval:2s}",
        initialDelayString = "${company.outbox.publisher.poll-interval:2s}"
    )
    public void publishPendingEvents() {
        publisher.publishAvailableEvents();
    }
}
