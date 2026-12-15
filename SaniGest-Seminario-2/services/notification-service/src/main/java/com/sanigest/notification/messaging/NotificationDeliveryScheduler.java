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
 * Ejecuta periódicamente el Delivery Worker. Solo existe (y solo habilita scheduling) con
 * {@code notification.delivery.enabled=true} <b>y</b> {@code notification.mail.enabled=true}; el modo CAPTURE y el destino
 * SMTP local autorizado ya son condición de arranque ({@code MailConfiguration}). {@code fixedDelay} en el scheduler de
 * un hilo de Spring evita rondas solapadas en la misma instancia; cada ronda solo reclama y encola, y vuelve de
 * inmediato. No hay bucles manuales ni un scheduler por notificación.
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
     * Disponibilidad del worker ({@code /actuator/health}, componente {@code notificationDelivery}). No forma parte de
     * liveness ni readiness y nunca consulta SMTP: Mailpit caído no reinicia el servicio ni detiene el consumidor Kafka;
     * se observa en las métricas de fallo. OUT_OF_SERVICE solo durante el apagado.
     */
    @Bean
    HealthIndicator notificationDeliveryHealthIndicator() {
        return () -> worker.acceptingWork() ? Health.up().build() : Health.outOfService().build();
    }
}
