package com.sanigest.customer.metrics;

import com.sanigest.errors.enums.ErrorCode;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

import org.springframework.stereotype.Component;

/**
 * {@value #OPERATIONS}: counter by {@code operation} (fixed name of the RPC) and {@code outcome} ({@code SUCCESS} or
 * the {@link ErrorCode}; {@code PERMISSION_DENIED} measures the denials). {@value #DURATION}: latency by
 * {@code operation} and {@code outcome} ({@code success}/{@code failure}). Never IDs, documents or emails.
 */
@Component
public class CustomerOperationMetrics {

    public static final String OPERATIONS = "sanigest.customer.operation";
    public static final String DURATION = "sanigest.customer.operation.duration";

    private final MeterRegistry registry;

    public CustomerOperationMetrics(MeterRegistry registry) {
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
        Counter.builder(OPERATIONS).description("Customer Service operations by result")
            .tag("operation", operation).tag("outcome", outcome).register(registry).increment();
    }

    private Timer timerFor(String operation, String outcome) {
        return Timer.builder(DURATION).description("Duration of Customer Service operations")
            .tag("operation", operation).tag("outcome", outcome).register(registry);
    }
}
