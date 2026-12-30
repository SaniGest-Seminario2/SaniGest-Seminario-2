package com.sanigest.notification.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import com.sanigest.notification.service.NotificationPayloadCleanupService;

/**
 * Periodic cleanup of the withdrawn encrypted material ({@link NotificationPayloadCleanupService}). Independent of the
 * Delivery
 * Worker: it also withdraws secrets of expired invitations when sending is disabled. It can be turned off with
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
            log.warn("Delivery: cleanup of encrypted material not completed ({}); it will be retried",
                error.getClass().getSimpleName());
        }
    }
}
