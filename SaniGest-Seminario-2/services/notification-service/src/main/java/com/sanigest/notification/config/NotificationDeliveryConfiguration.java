package com.sanigest.notification.config;

import com.sanigest.notification.config.properties.NotificationDeliveryProperties;
import com.sanigest.notification.config.properties.NotificationMailProperties;
import com.sanigest.notification.policy.NotificationRetryPolicy;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.mail.autoconfigure.MailProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers {@link NotificationDeliveryProperties} and checks on startup that the lease covers, with a margin, the
 * slowest possible SMTP send ({@code mail.smtp.connectiontimeout + timeout + writetimeout}, validated by
 * {@link MailConfiguration}).
 * The lease does not replace those infrastructure timeouts: it only has to be longer than them, so that a delivery in
 * progress does not lose its claim while talking to the server.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(NotificationDeliveryProperties.class)
public class NotificationDeliveryConfiguration {

    private static final Logger log = LoggerFactory.getLogger(NotificationDeliveryConfiguration.class);

    public NotificationDeliveryConfiguration(NotificationDeliveryProperties delivery, NotificationMailProperties mail,
                                             MailProperties mailProperties) {
        delivery.requireLeaseCovers(smtpWorstCase(mailProperties));
        if (delivery.enabled() && !mail.enabled()) {
            log.warn("notification.delivery.enabled=true but notification.mail.enabled=false: the Delivery Worker does not "
                + "start and the notifications stay PENDING (without using up attempts)");
        } else if (delivery.enabled()) {
            log.info("Delivery Worker enabled: mode {}, max-concurrency={}, batch-size={}, lease={}, max-attempts={}, "
                    + "retry-ambiguous-delivery={}", mail.mode(), delivery.maxConcurrency(), delivery.batchSize(),
                delivery.leaseDuration(), delivery.maxAttempts(), delivery.retryAmbiguousDelivery());
        }
    }

    @Bean
    public NotificationRetryPolicy notificationRetryPolicy(NotificationDeliveryProperties delivery) {
        return new NotificationRetryPolicy(delivery);
    }

    /** Sum of the SMTP timeouts in milliseconds ({@link MailConfiguration} already requires them to be positive). */
    static Duration smtpWorstCase(MailProperties mail) {
        long total = 0;
        for (String key : MailConfiguration.REQUIRED_TIMEOUTS) {
            String value = mail.getProperties().get(key);
            try {
                total += value == null ? 0 : Math.max(0, Long.parseLong(value.strip()));
            } catch (NumberFormatException exception) {
                // MailConfiguration rejects the value on startup.
            }
        }
        return Duration.ofMillis(total);
    }
}
