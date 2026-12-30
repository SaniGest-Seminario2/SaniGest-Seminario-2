package com.sanigest.notification.messaging;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import com.sanigest.notification.service.NotificationDeliveryWorker;

/**
 * Runs the Delivery Worker periodically. It only exists (and only enables scheduling) with
 * {@code notification.delivery.enabled=true} <b>and</b> {@code notification.mail.enabled=true}; CAPTURE mode and the
 * authorized local SMTP target are already a startup condition ({@code MailConfiguration}). {@code fixedDelay} on Spring's
 * single-thread scheduler avoids overlapping rounds in the same instance; each round only claims and enqueues, and returns
 * immediately. There are no manual loops or a scheduler per notification.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "notification", name = {"delivery.enabled", "mail.enabled"}, havingValue = "true")
public class NotificationDeliveryScheduler {

    private final NotificationDeliveryWorker worker;

    public NotificationDeliveryScheduler(NotificationDeliveryWorker worker) {
        this.worker = worker;
    }

    @Scheduled(
        fixedDelayString = "${notification.delivery.poll-interval:2s}",
        initialDelayString = "${notification.delivery.poll-interval:2s}"
    )
    public void processPendingNotifications() {
        worker.processAvailableNotifications();
    }

    /**
     * Availability of the worker ({@code /actuator/health}, component {@code notificationDelivery}). It is not part of
     * liveness or readiness and never queries SMTP: Mailpit being down neither restarts the service nor stops the Kafka
     * consumer; it is observed in the failure metrics. OUT_OF_SERVICE only during shutdown.
     */
    @Bean
    HealthIndicator notificationDeliveryHealthIndicator() {
        return () -> worker.acceptingWork() ? Health.up().build() : Health.outOfService().build();
    }
}
