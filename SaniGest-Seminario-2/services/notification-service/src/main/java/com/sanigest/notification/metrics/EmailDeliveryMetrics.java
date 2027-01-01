package com.sanigest.notification.metrics;

import com.sanigest.notification.enums.failure.MailDeliveryFailure;
import com.sanigest.notification.enums.type.MailDeliveryMode;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

import org.springframework.stereotype.Component;

/**
 * SMTP delivery metrics. Bounded labels: {@code mode}, {@code errorCategory} ({@link MailDeliveryFailure}),
 * {@code disposition} and {@code result}. Never email, token, invitationId, notificationId, Message-ID or company.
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

    public void recordAccepted(MailDeliveryMode mode, Duration duration) {
        Counter.builder("sanigest.notification.email.accepted")
            .description("Emails accepted by the SMTP server (in CAPTURE: captured by Mailpit)")
            .tag("mode", mode.name())
            .register(registry).increment();
        timerFor("ACCEPTED").record(duration);
    }

    public void recordFailure(MailDeliveryFailure failure, Duration duration) {
        Counter.builder("sanigest.notification.email.failure")
            .description("Emails not accepted by the SMTP server or with an unknown result")
            .tag("errorCategory", failure.name())
            .tag("disposition", failure.disposition().name())
            .register(registry).increment();
        if (failure == MailDeliveryFailure.MAIL_CONNECTION_FAILED || failure == MailDeliveryFailure.MAIL_CONNECTION_TIMEOUT) {
            Counter.builder("sanigest.notification.email.connection.failure")
                .description("Connection failures with the SMTP server")
                .tag("errorCategory", failure.name())
                .register(registry).increment();
        }
        if (failure.disposition() == MailDeliveryFailure.Disposition.UNKNOWN) {
            Counter.builder("sanigest.notification.email.delivery.unknown")
                .description("Sends whose result is unknown (the server may have accepted the message)")
                .register(registry).increment();
        }
        timerFor("FAILED").record(duration);
    }

    private Timer timerFor(String result) {
        return Timer.builder("sanigest.notification.email.duration")
            .description("Duration of an SMTP delivery attempt")
            .tag("result", result)
            .register(registry);
    }
}
