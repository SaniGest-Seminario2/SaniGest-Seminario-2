package com.sanigest.company.messaging;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Runs the publisher periodically. It only exists (and only enables scheduling) with
 * {@code company.outbox.publisher.enabled=true}. {@code fixedDelay} on Spring's single-thread scheduler avoids
 * overlapping rounds in the same instance; each round only queues work and returns immediately.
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
