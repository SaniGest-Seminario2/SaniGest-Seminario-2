package com.sanigest.company.metrics;

import com.sanigest.errors.enums.ErrorCode;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

import org.springframework.stereotype.Component;

/**
 * AcceptInvitation metrics. Only low-cardinality tags ({@code replayed}, {@code code},
 * {@code outcome}); never token, email, userId, invitationId, companyId or membershipId.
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

    public void recordSuccess(boolean replayed, Duration elapsed) {
        Counter.builder(SUCCESS).description("Accepted invitations (replayed=true: repeated without effects)")
            .tag("replayed", Boolean.toString(replayed)).register(registry).increment();
        timerFor("success").record(elapsed);
    }

    /** {@code ALREADY_EXISTS} is also counted as a conflict (existing membership or race). */
    public void recordFailure(ErrorCode code, Duration elapsed) {
        Counter.builder(FAILURE).description("Rejected or failed acceptances, by code")
            .tag("code", code.name()).register(registry).increment();
        if (code == ErrorCode.ALREADY_EXISTS) {
            Counter.builder(CONFLICT).description("Conflicting acceptances").register(registry).increment();
        }
        timerFor("failure").record(elapsed);
    }

    private Timer timerFor(String outcome) {
        return Timer.builder(DURATION).description("Duration of AcceptInvitation in Company Service")
            .tag("outcome", outcome).register(registry);
    }
}
