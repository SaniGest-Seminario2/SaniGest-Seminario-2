package com.sanigest.notification.config;

import com.sanigest.notification.policy.SmtpTargetPolicy;
import com.sanigest.notification.policy.SmtpTargetPolicy.SmtpTarget;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.mail.autoconfigure.MailProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Configuración SMTP: registra {@link NotificationMailProperties} y comprueba al arrancar que {@code spring.mail.*} es
 * coherente (host, puerto y timeouts positivos) y que el destino es un servidor de captura local autorizado
 * ({@link SmtpTargetPolicy}, modo {@link MailDeliveryMode#CAPTURE}). No abre conexiones ni envía correos: el
 * {@code JavaMailSender} lo crea la autoconfiguración de Spring Boot y lo usa {@code SmtpEmailSender}.
 * <p>
 * La comprobación se aplica también con el envío deshabilitado: una configuración externa se rechaza siempre.
 * Los mensajes de error nombran la propiedad, nunca su valor.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({NotificationMailProperties.class, MailProperties.class})
public class MailConfiguration {

    static final List<String> REQUIRED_TIMEOUTS = List.of(
        "mail.smtp.connectiontimeout", "mail.smtp.timeout", "mail.smtp.writetimeout");

    /** Dominios reservados (RFC 2606/6761) o locales: en CAPTURE el remitente no puede suplantar un dominio real. */
    static final List<String> CAPTURE_SENDER_DOMAINS = List.of(
        ".local", ".localhost", ".test", ".example", ".invalid", "example.com", "example.net", "example.org");

    public MailConfiguration(MailProperties mail, NotificationMailProperties notificationMail) {
        validate(mail);
        validateMode(mail, notificationMail);
    }

    static void validate(MailProperties mail) {
        if (mail.getHost() == null || mail.getHost().isBlank()) {
            throw new IllegalStateException("spring.mail.host es obligatorio");
        }
        Integer port = mail.getPort();
        if (port == null || port < 1 || port > 65535) {
            throw new IllegalStateException("spring.mail.port debe estar entre 1 y 65535");
        }
        Map<String, String> properties = mail.getProperties();
        for (String key : REQUIRED_TIMEOUTS) {
            String value = properties.get(key);
            long millis;
            try {
                millis = value == null ? -1 : Long.parseLong(value.strip());
            } catch (NumberFormatException e) {
                millis = -1;
            }
            if (millis <= 0) {
                throw new IllegalStateException("spring.mail.properties." + key + " debe ser un número positivo de milisegundos");
            }
        }
    }

    static void validateMode(MailProperties mail, NotificationMailProperties notificationMail) {
        switch (notificationMail.mode()) {
            case CAPTURE -> {
                SmtpTargetPolicy.requireCaptureTarget(target(mail), notificationMail.allowedSmtpHosts());
                if (!isReservedSenderDomain(notificationMail.fromAddress())) {
                    throw new IllegalStateException("notification.mail.from-address debe usar un dominio local o "
                        + "reservado en modo CAPTURE (p. ej. sanigest.local)");
                }
            }
        }
    }

    static SmtpTarget target(MailProperties mail) {
        return new SmtpTarget(mail.getHost(), mail.getProtocol(), mail.getUsername(), mail.getPassword(),
            mail.getJndiName(), mail.getProperties());
    }

    static boolean isReservedSenderDomain(String address) {
        String domain = address.substring(address.lastIndexOf('@') + 1).strip().toLowerCase(Locale.ROOT);
        return CAPTURE_SENDER_DOMAINS.stream().anyMatch(d -> d.startsWith(".")
            ? domain.endsWith(d)
            : domain.equals(d) || domain.endsWith("." + d));
    }
}
