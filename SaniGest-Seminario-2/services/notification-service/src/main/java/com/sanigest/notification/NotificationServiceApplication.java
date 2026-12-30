package com.sanigest.notification;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * Notification Service: recording and life cycle of notifications.
 * <p>
 * It consumes Kafka events (Inbox Pattern) and, with {@code notification.delivery.enabled=true}, delivers the pending
 * notifications over SMTP (only Mailpit at this stage) with the Delivery Worker.
 * {@link UserDetailsServiceAutoConfiguration} is excluded because the service has no users of its own: it avoids the in-memory user with a generated password (and
 * its log line).
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class NotificationServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(NotificationServiceApplication.class, args);
    }
}
