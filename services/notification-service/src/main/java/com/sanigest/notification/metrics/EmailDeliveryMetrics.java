package com.sanigest.notification.metrics;

import com.sanigest.notification.enums.MailDeliveryMode;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

import org.springframework.stereotype.Component;
import com.sanigest.notification.enums.MailDeliveryFailure;

/**
 * Métricas de entrega SMTP. Etiquetas acotadas: {@code mode}, {@code errorCategory} ({@link MailDeliveryFailure}),
 * {@code disposition} y {@code result}. Nunca correo, token, invitationId, notificationId, Message-ID ni empresa.
 * <ul>
 *   <li>{@code sanigest.notification.email.accepted{mode}}</li>
 *   <li>{@code sanigest.notification.email.failure{errorCategory,disposition}}</li>
 *   <li>{@code sanigest.notification.email.duration{result}} ({@code ACCEPTED} | {@code FAILED})</li>
 *   <li>{@code sanigest.notification.email.connection.failure{errorCategory}}</li>
 *   <li>{@code sanigest.notification.email.delivery.unknown}</li>
 * </ul>
 */
@Component
public class EmailDeliveryMetrics {

    private final MeterRegistry registry;

    public EmailDeliveryMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void accepted(MailDeliveryMode mode, Duration duration) {
        Counter.builder("sanigest.notification.email.accepted")
            .description("Correos aceptados por el servidor SMTP (en CAPTURE: capturados por Mailpit)")
            .tag("mode", mode.name())
            .register(registry).increment();
        timer("ACCEPTED").record(duration);
    }

    public void failure(MailDeliveryFailure failure, Duration duration) {
        Counter.builder("sanigest.notification.email.failure")
            .description("Correos no aceptados por el servidor SMTP o con resultado desconocido")
            .tag("errorCategory", failure.name())
            .tag("disposition", failure.disposition().name())
            .register(registry).increment();
        if (failure == MailDeliveryFailure.MAIL_CONNECTION_FAILED || failure == MailDeliveryFailure.MAIL_CONNECTION_TIMEOUT) {
            Counter.builder("sanigest.notification.email.connection.failure")
                .description("Fallos de conexión con el servidor SMTP")
                .tag("errorCategory", failure.name())
                .register(registry).increment();
        }
        if (failure.disposition() == MailDeliveryFailure.Disposition.UNKNOWN) {
            Counter.builder("sanigest.notification.email.delivery.unknown")
                .description("Envíos cuyo resultado es desconocido (el servidor pudo aceptar el mensaje)")
                .register(registry).increment();
        }
        timer("FAILED").record(duration);
    }

    private Timer timer(String result) {
        return Timer.builder("sanigest.notification.email.duration")
            .description("Duración de un intento de entrega SMTP")
            .tag("result", result)
            .register(registry);
    }
}
