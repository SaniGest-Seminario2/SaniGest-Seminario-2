package com.sanigest.customer.metrics;

import com.sanigest.errors.ErrorCode;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

import org.springframework.stereotype.Component;

/**
 * {@value #OPERATIONS}: contador por {@code operation} (nombre fijo del RPC) y {@code outcome} ({@code SUCCESS} o el
 * {@link ErrorCode}; {@code PERMISSION_DENIED} mide las denegaciones). {@value #DURATION}: latencia por
 * {@code operation} y {@code outcome} ({@code success}/{@code failure}). Nunca IDs, documentos ni correos.
 */
@Component
public class CustomerOperationMetrics {

    public static final String OPERATIONS = "sanigest.customer.operation";
    public static final String DURATION = "sanigest.customer.operation.duration";

    private final MeterRegistry registry;

    public CustomerOperationMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void succeeded(String operation, Duration elapsed) {
        count(operation, "SUCCESS");
        timer(operation, "success").record(elapsed);
    }

    public void failed(String operation, ErrorCode code, Duration elapsed) {
        count(operation, code.name());
        timer(operation, "failure").record(elapsed);
    }

    private void count(String operation, String outcome) {
        Counter.builder(OPERATIONS).description("Operaciones de Customer Service por resultado")
            .tag("operation", operation).tag("outcome", outcome).register(registry).increment();
    }

    private Timer timer(String operation, String outcome) {
        return Timer.builder(DURATION).description("Duración de las operaciones de Customer Service")
            .tag("operation", operation).tag("outcome", outcome).register(registry);
    }
}
