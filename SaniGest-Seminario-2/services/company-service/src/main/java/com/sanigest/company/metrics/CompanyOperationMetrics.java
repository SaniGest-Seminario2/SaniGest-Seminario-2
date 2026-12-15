package com.sanigest.company.metrics;

import com.sanigest.errors.ErrorCode;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

import org.springframework.stereotype.Component;

/**
 * Métricas de las operaciones de gestión (consultas, invitaciones, miembros, autorización distribuida).
 * <ul>
 *   <li>{@value #OPERATIONS}: contador con {@code operation} (nombre fijo del caso de uso) y {@code outcome}
 *       ({@code SUCCESS} o el {@link ErrorCode}). {@code outcome=PERMISSION_DENIED} mide las denegaciones de
 *       autorización.</li>
 *   <li>{@value #DURATION}: latencia por {@code operation} y {@code outcome} ({@code success}/{@code failure}).</li>
 * </ul>
 * Solo etiquetas de baja cardinalidad: nunca IDs de empresa, usuario, invitación, correos ni tokens.
 */
@Component
public class CompanyOperationMetrics {

    public static final String OPERATIONS = "sanigest.company.operation";
    public static final String DURATION = "sanigest.company.operation.duration";

    private final MeterRegistry registry;

    public CompanyOperationMetrics(MeterRegistry registry) {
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
        Counter.builder(OPERATIONS).description("Operaciones de Company Service por resultado")
            .tag("operation", operation).tag("outcome", outcome).register(registry).increment();
    }

    private Timer timer(String operation, String outcome) {
        return Timer.builder(DURATION).description("Duración de las operaciones de Company Service")
            .tag("operation", operation).tag("outcome", outcome).register(registry);
    }
}
