package com.sanigest.notification.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import com.sanigest.notification.service.NotificationPayloadCleanupService;

/**
 * Limpieza periódica del material cifrado retirado ({@link NotificationPayloadCleanupService}). Independiente del Delivery
 * Worker: también retira secretos de invitaciones vencidas cuando el envío está deshabilitado. Desactivable con
 * {@code notification.delivery.cleanup-enabled=false}.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "notification.delivery", name = "cleanup-enabled", havingValue = "true", matchIfMissing = true)
public class NotificationPayloadCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(NotificationPayloadCleanupScheduler.class);

    private final NotificationPayloadCleanupService cleanup;

    public NotificationPayloadCleanupScheduler(NotificationPayloadCleanupService cleanup) {
        this.cleanup = cleanup;
    }

    @Scheduled(
        fixedDelayString = "${notification.delivery.cleanup-interval:5m}",
        initialDelayString = "${notification.delivery.cleanup-interval:5m}"
    )
    public void clearRetiredSecrets() {
        try {
            cleanup.clearRetiredSecrets();
        } catch (RuntimeException error) {
            log.warn("Delivery: limpieza de material cifrado no completada ({}); se reintentará",
                error.getClass().getSimpleName());
        }
    }
}
