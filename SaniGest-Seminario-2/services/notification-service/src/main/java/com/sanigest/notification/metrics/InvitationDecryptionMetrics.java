package com.sanigest.notification.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

import org.springframework.stereotype.Component;
import com.sanigest.notification.enums.DecryptionFailure;

/**
 * Métricas del descifrado de invitaciones. Etiquetas acotadas: {@code reason} ({@link DecryptionFailure}),
 * {@code category} y {@code result}. Nunca token, correo, ciphertext, keyId, notificationId, eventId ni
 * invitationId.
 * <ul>
 *   <li>{@code sanigest.notification.decryption.success}</li>
 *   <li>{@code sanigest.notification.decryption.failure{reason,category}}: incluye fallos de clave
 *       ({@code category=KEY_MANAGEMENT}) y de integridad ({@code category=INTEGRITY}).</li>
 *   <li>{@code sanigest.notification.decryption.duration{result}}</li>
 * </ul>
 */
@Component
public class InvitationDecryptionMetrics {

    private final MeterRegistry registry;
    private final Counter success;

    public InvitationDecryptionMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.success = Counter.builder("sanigest.notification.decryption.success")
            .description("Tokens de invitación recuperados").register(registry);
    }

    public void success(Duration duration) {
        success.increment();
        timer("SUCCESS").record(duration);
    }

    public void failure(DecryptionFailure failure, Duration duration) {
        Counter.builder("sanigest.notification.decryption.failure")
            .description("Tokens de invitación no recuperados")
            .tag("reason", failure.name())
            .tag("category", failure.category().name())
            .register(registry).increment();
        timer("FAILURE").record(duration);
    }

    private Timer timer(String result) {
        return Timer.builder("sanigest.notification.decryption.duration").tag("result", result).register(registry);
    }
}
