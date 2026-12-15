package com.sanigest.notification.config;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.mail.autoconfigure.MailProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Registra {@link NotificationDeliveryProperties} y comprueba al arrancar que el lease cubre con margen el envío SMTP más
 * lento posible ({@code mail.smtp.connectiontimeout + timeout + writetimeout}, validados por {@link MailConfiguration}).
 * El lease no sustituye a esos timeouts de infraestructura: solo debe ser mayor que ellos, para que una entrega en curso
 * no pierda su reclamación mientras habla con el servidor.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(NotificationDeliveryProperties.class)
public class NotificationDeliveryConfiguration {

    private static final Logger log = LoggerFactory.getLogger(NotificationDeliveryConfiguration.class);

    public NotificationDeliveryConfiguration(NotificationDeliveryProperties delivery, NotificationMailProperties mail,
                                             MailProperties mailProperties) {
        delivery.requireLeaseCovers(smtpWorstCase(mailProperties));
        if (delivery.enabled() && !mail.enabled()) {
            log.warn("notification.delivery.enabled=true pero notification.mail.enabled=false: el Delivery Worker no se "
                + "activa y las notificaciones quedan PENDING (sin consumir intentos)");
        } else if (delivery.enabled()) {
            log.info("Delivery Worker habilitado: modo {}, max-concurrency={}, batch-size={}, lease={}, max-attempts={}, "
                    + "retry-ambiguous-delivery={}", mail.mode(), delivery.maxConcurrency(), delivery.batchSize(),
                delivery.leaseDuration(), delivery.maxAttempts(), delivery.retryAmbiguousDelivery());
        }
    }

    /** Suma de los timeouts SMTP en milisegundos ({@link MailConfiguration} ya exige que sean positivos). */
    static Duration smtpWorstCase(MailProperties mail) {
        long total = 0;
        for (String key : MailConfiguration.REQUIRED_TIMEOUTS) {
            String value = mail.getProperties().get(key);
            try {
                total += value == null ? 0 : Math.max(0, Long.parseLong(value.strip()));
            } catch (NumberFormatException e) {
                // MailConfiguration rechaza el valor al arrancar.
            }
        }
        return Duration.ofMillis(total);
    }
}
