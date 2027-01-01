package com.sanigest.notification.config;

import com.sanigest.notification.config.properties.NotificationMailProperties;
import com.sanigest.notification.policy.SmtpTargetPolicy;
import com.sanigest.notification.policy.SmtpTargetPolicy.SmtpTarget;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.mail.autoconfigure.MailProperties;
import org.springframework.context.annotation.Configuration;

/**
 * SMTP configuration: it registers {@link NotificationMailProperties} and checks on startup that {@code spring.mail.*}
 * is consistent (host, port and positive timeouts) and that the target is an authorized local capture server
 * ({@link SmtpTargetPolicy}, mode {@link MailDeliveryMode#CAPTURE}). It opens no connections and sends no emails:
 * Spring Boot's autoconfiguration creates the {@code JavaMailSender} and {@code SmtpEmailSender} uses it.
 * <p>
 * The check also applies with sending disabled: an external configuration is always rejected.
 * The error messages name the property, never its value.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({NotificationMailProperties.class, MailProperties.class})
public class MailConfiguration {

    static final List<String> REQUIRED_TIMEOUTS = List.of(
        "mail.smtp.connectiontimeout", "mail.smtp.timeout", "mail.smtp.writetimeout");

    /** Reserved (RFC 2606/6761) or local domains: in CAPTURE the sender cannot impersonate a real domain. */
    static final List<String> CAPTURE_SENDER_DOMAINS = List.of(
        ".local", ".localhost", ".test", ".example", ".invalid", "example.com", "example.net", "example.org");

    public MailConfiguration(MailProperties mail, NotificationMailProperties notificationMail) {
        validate(mail);
        validateMode(mail, notificationMail);
    }

    static void validate(MailProperties mail) {
        if (mail.getHost() == null || mail.getHost().isBlank()) {
            throw new IllegalStateException("spring.mail.host is required");
        }
        Integer port = mail.getPort();
        if (port == null || port < 1 || port > 65535) {
            throw new IllegalStateException("spring.mail.port must be between 1 and 65535");
        }
        Map<String, String> properties = mail.getProperties();
        for (String key : REQUIRED_TIMEOUTS) {
            String value = properties.get(key);
            long millis;
            try {
                millis = value == null ? -1 : Long.parseLong(value.strip());
            } catch (NumberFormatException exception) {
                millis = -1;
            }
            if (millis <= 0) {
                throw new IllegalStateException("spring.mail.properties." + key + " must be a positive number of milliseconds");
            }
        }
    }

    static void validateMode(MailProperties mail, NotificationMailProperties notificationMail) {
        switch (notificationMail.mode()) {
            case CAPTURE -> {
                SmtpTargetPolicy.requireCaptureTarget(toTarget(mail), notificationMail.allowedSmtpHosts());
                if (!isReservedSenderDomain(notificationMail.fromAddress())) {
                    throw new IllegalStateException("notification.mail.from-address must use a local or reserved "
                        + "domain in CAPTURE mode (e.g. sanigest.local)");
                }
            }
        }
    }

    static SmtpTarget toTarget(MailProperties mail) {
        return new SmtpTarget(mail.getHost(), mail.getProtocol(), mail.getUsername(), mail.getPassword(),
            mail.getJndiName(), mail.getProperties());
    }

    static boolean isReservedSenderDomain(String address) {
        String domain = address.substring(address.lastIndexOf('@') + 1).strip().toLowerCase(Locale.ROOT);
        return CAPTURE_SENDER_DOMAINS.stream().anyMatch(reservedDomain -> reservedDomain.startsWith(".")
            ? domain.endsWith(reservedDomain)
            : domain.equals(reservedDomain) || domain.endsWith("." + reservedDomain));
    }
}
