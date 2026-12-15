package com.sanigest.notification;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * Notification Service: registro y ciclo de vida de notificaciones.
 * <p>
 * Consume eventos Kafka (Inbox Pattern) y, con {@code notification.delivery.enabled=true}, entrega las notificaciones
 * pendientes por SMTP (solo Mailpit en esta etapa) con el Delivery Worker. Se excluye
 * {@link UserDetailsServiceAutoConfiguration} porque el servicio no tiene usuarios propios: evita el usuario en memoria con contraseña generada (y su línea de log).
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class NotificationServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(NotificationServiceApplication.class, args);
    }
}
