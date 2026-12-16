package com.sanigest.purchasing.metrics;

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
public class PurchasingOperationMetrics {

    public static final String OPERATIONS = "sanigest.purchasing.operation";
    public static final String DURATION = "sanigest.purchasing.operation.duration";

    private final MeterRegistry registry;

    public PurchasingOperationMetrics(MeterRegistry registry) {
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
        Counter.builder(OPERATIONS).description("Operaciones de Purchasing Service por resultado")
            .tag("operation", operation).tag("outcome", outcome).register(registry).increment();
    }

    private Timer timer(String operation, String outcome) {
        return Timer.builder(DURATION).description("Duración de las operaciones de Purchasing Service")
            .tag("operation", operation).tag("outcome", outcome).register(registry);
    }
}
