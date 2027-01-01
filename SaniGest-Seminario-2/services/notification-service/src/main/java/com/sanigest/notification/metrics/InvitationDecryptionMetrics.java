package com.sanigest.notification.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

import org.springframework.stereotype.Component;
import com.sanigest.notification.enums.failure.DecryptionFailure;

/**
 * Metrics of invitation decryption. Bounded labels: {@code reason} ({@link DecryptionFailure}),
 * {@code category} and {@code result}. Never token, email, ciphertext, keyId, notificationId, eventId or
 * invitationId.
 * <ul>
 *   <li>{@code sanigest.notification.decryption.success}</li>
 *   <li>{@code sanigest.notification.decryption.failure{reason,category}}: it includes key failures
 *       ({@code category=KEY_MANAGEMENT}) and integrity ones ({@code category=INTEGRITY}).</li>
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
            .description("Invitation tokens recovered").register(registry);
    }

    public void recordSuccess(Duration duration) {
        success.increment();
        timerFor("SUCCESS").record(duration);
    }

    public void recordFailure(DecryptionFailure failure, Duration duration) {
        Counter.builder("sanigest.notification.decryption.failure")
            .description("Invitation tokens not recovered")
            .tag("reason", failure.name())
            .tag("category", failure.category().name())
            .register(registry).increment();
        timerFor("FAILURE").record(duration);
    }

    private Timer timerFor(String result) {
        return Timer.builder("sanigest.notification.decryption.duration").tag("result", result).register(registry);
    }
}
