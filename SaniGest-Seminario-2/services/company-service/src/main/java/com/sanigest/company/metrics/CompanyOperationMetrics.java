package com.sanigest.company.metrics;

import com.sanigest.errors.enums.ErrorCode;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

import org.springframework.stereotype.Component;

/**
 * Metrics of the management operations (queries, invitations, members, distributed authorization).
 * <ul>
 *   <li>{@value #OPERATIONS}: counter with {@code operation} (fixed name of the use case) and {@code outcome}
 *       ({@code SUCCESS} or the {@link ErrorCode}). {@code outcome=PERMISSION_DENIED} measures the authorization
 *       denials.</li>
 *   <li>{@value #DURATION}: latency by {@code operation} and {@code outcome} ({@code success}/{@code failure}).</li>
 * </ul>
 * Only low-cardinality tags: never company, user or invitation IDs, emails or tokens.
 */
@Component
public class CompanyOperationMetrics {

    public static final String OPERATIONS = "sanigest.company.operation";
    public static final String DURATION = "sanigest.company.operation.duration";

    private final MeterRegistry registry;

    public CompanyOperationMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void recordSuccess(String operation, Duration elapsed) {
        count(operation, "SUCCESS");
        timerFor(operation, "success").record(elapsed);
    }

    public void recordFailure(String operation, ErrorCode code, Duration elapsed) {
        count(operation, code.name());
        timerFor(operation, "failure").record(elapsed);
    }

    private void count(String operation, String outcome) {
        Counter.builder(OPERATIONS).description("Company Service operations by result")
            .tag("operation", operation).tag("outcome", outcome).register(registry).increment();
    }

    private Timer timerFor(String operation, String outcome) {
        return Timer.builder(DURATION).description("Duration of Company Service operations")
            .tag("operation", operation).tag("outcome", outcome).register(registry);
    }
}
