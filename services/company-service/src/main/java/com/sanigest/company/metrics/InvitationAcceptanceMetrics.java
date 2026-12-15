package com.sanigest.company.metrics;

import com.sanigest.errors.ErrorCode;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

import org.springframework.stereotype.Component;

/**
 * Métricas de AcceptInvitation. Solo etiquetas de baja cardinalidad ({@code replayed}, {@code code},
 * {@code outcome}); nunca token, correo, userId, invitationId, companyId ni membershipId.
 */
@Component
public class InvitationAcceptanceMetrics {

    public static final String SUCCESS = "sanigest.company.invitation.accept.success";
    public static final String FAILURE = "sanigest.company.invitation.accept.failure";
    public static final String CONFLICT = "sanigest.company.invitation.accept.conflict";
    public static final String DURATION = "sanigest.company.invitation.accept.duration";

    private final MeterRegistry registry;

    public InvitationAcceptanceMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void succeeded(boolean replayed, Duration elapsed) {
        Counter.builder(SUCCESS).description("Invitaciones aceptadas (replayed=true: repetición sin efectos)")
            .tag("replayed", Boolean.toString(replayed)).register(registry).increment();
        timer("success").record(elapsed);
    }

    /** {@code ALREADY_EXISTS} se cuenta además como conflicto (membresía existente o carrera). */
    public void failed(ErrorCode code, Duration elapsed) {
        Counter.builder(FAILURE).description("Aceptaciones rechazadas o fallidas, por código")
            .tag("code", code.name()).register(registry).increment();
        if (code == ErrorCode.ALREADY_EXISTS) {
            Counter.builder(CONFLICT).description("Aceptaciones en conflicto").register(registry).increment();
        }
        timer("failure").record(elapsed);
    }

    private Timer timer(String outcome) {
        return Timer.builder(DURATION).description("Duración de AcceptInvitation en Company Service")
            .tag("outcome", outcome).register(registry);
    }
}
