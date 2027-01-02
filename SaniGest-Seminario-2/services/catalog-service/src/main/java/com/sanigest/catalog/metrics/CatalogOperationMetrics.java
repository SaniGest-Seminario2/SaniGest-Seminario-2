package com.sanigest.catalog.metrics;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.grpc.GrpcUnaryHandler;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;
import java.util.function.Consumer;

import org.springframework.stereotype.Component;

/**
 * {@value #OPERATIONS}: counter by {@code operation} (fixed name of the RPC) and {@code outcome} ({@code SUCCESS} or
 * the {@link ErrorCode}; {@code PERMISSION_DENIED} measures the denials). {@value #DURATION}: latency by
 * {@code operation} and {@code outcome} ({@code success}/{@code failure}). Never IDs, documents or emails.
 */
@Component
public class CatalogOperationMetrics {

    public static final String OPERATIONS = "sanigest.catalog.operation";
    public static final String DURATION = "sanigest.catalog.operation.duration";

    private final MeterRegistry registry;

    public CatalogOperationMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /** Measures one operation; {@code onSuccess} runs after recording it, to log what changed. */
    public <T> GrpcUnaryHandler.Listener<T> metricsListener(String operation, Consumer<T> onSuccess) {
        return new GrpcUnaryHandler.Listener<>() {
            @Override
            public void recordSuccess(T response, Duration elapsed) {
                CatalogOperationMetrics.this.recordSuccess(operation, elapsed);
                onSuccess.accept(response);
            }

            @Override
            public void recordFailure(ErrorCode code, Duration elapsed) {
                CatalogOperationMetrics.this.recordFailure(operation, code, elapsed);
            }
        };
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
        Counter.builder(OPERATIONS).description("Catalog Service operations by result")
            .tag("operation", operation).tag("outcome", outcome).register(registry).increment();
    }

    private Timer timerFor(String operation, String outcome) {
        return Timer.builder(DURATION).description("Duration of Catalog Service operations")
            .tag("operation", operation).tag("outcome", outcome).register(registry);
    }
}
