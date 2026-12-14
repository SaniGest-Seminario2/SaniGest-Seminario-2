package com.sanigest.notification.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

import org.springframework.stereotype.Component;
import com.sanigest.notification.enums.RenderingFailure;

/**
 * Métricas de preparación de correos. Etiquetas acotadas: {@code notificationType}, {@code templateKey},
 * {@code templateVersion}, {@code errorCategory} ({@link RenderingFailure}) y {@code result}. Nunca notificationId,
 * eventId, correo, token, enlace ni nombre de empresa.
 * <ul>
 *   <li>{@code sanigest.notification.template.render.success{notificationType,templateKey,templateVersion}}</li>
 *   <li>{@code sanigest.notification.template.render.failure{notificationType,errorCategory}}</li>
 *   <li>{@code sanigest.notification.template.render.duration{notificationType,result}}</li>
 *   <li>{@code sanigest.notification.template.not_found{templateKey}}</li>
 *   <li>{@code sanigest.notification.link.build.failure{errorCategory}}</li>
 * </ul>
 */
@Component
public class RenderingMetrics {

    private final MeterRegistry registry;

    public RenderingMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void success(String notificationType, String templateKey, int templateVersion, Duration duration) {
        Counter.builder("sanigest.notification.template.render.success")
            .description("Correos preparados (renderizados, no enviados)")
            .tag("notificationType", notificationType)
            .tag("templateKey", templateKey)
            .tag("templateVersion", Integer.toString(templateVersion))
            .register(registry).increment();
        timer(notificationType, "SUCCESS").record(duration);
    }

    public void failure(String notificationType, RenderingFailure failure, Duration duration) {
        Counter.builder("sanigest.notification.template.render.failure")
            .description("Correos que no pudieron prepararse")
            .tag("notificationType", notificationType)
            .tag("errorCategory", failure.name())
            .register(registry).increment();
        timer(notificationType, "FAILURE").record(duration);
    }

    public void templateNotFound(String templateKey) {
        Counter.builder("sanigest.notification.template.not_found")
            .description("Plantillas del catálogo ausentes en el classpath")
            .tag("templateKey", templateKey)
            .register(registry).increment();
    }

    public void linkBuildFailure(RenderingFailure failure) {
        Counter.builder("sanigest.notification.link.build.failure")
            .description("Enlaces de invitación que no pudieron construirse")
            .tag("errorCategory", failure.name())
            .register(registry).increment();
    }

    private Timer timer(String notificationType, String result) {
        return Timer.builder("sanigest.notification.template.render.duration")
            .tag("notificationType", notificationType)
            .tag("result", result)
            .register(registry);
    }
}
