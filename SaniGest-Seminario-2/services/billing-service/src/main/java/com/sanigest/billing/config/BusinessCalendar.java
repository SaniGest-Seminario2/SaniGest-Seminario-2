package com.sanigest.billing.config;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

import org.springframework.stereotype.Component;

/**
 * "Hoy" de negocio: la fecha en la zona horaria de la empresa. Company Service solo admite {@value #ZONE} en la
 * configuración ({@code general.timezone}), así que no se consulta por empresa; si eso cambia, este es el único lugar
 * que la resuelve. Usa el {@link Clock} del servicio: las pruebas lo fijan.
 */
@Component
public class BusinessCalendar {

    public static final String ZONE = "America/Santo_Domingo";
    private static final ZoneId ZONE_ID = ZoneId.of(ZONE);

    private final Clock clock;

    public BusinessCalendar(Clock clock) {
        this.clock = clock;
    }

    public LocalDate today() {
        return LocalDate.now(clock.withZone(ZONE_ID));
    }

    /** Hora de negocio. */
    public LocalTime time() {
        return LocalTime.now(clock.withZone(ZONE_ID));
    }

    /** Días de atraso con saldo pendiente: 0 si vence hoy o después. */
    public static int daysOverdue(LocalDate dueDate, LocalDate today) {
        return (int) Math.max(0, ChronoUnit.DAYS.between(dueDate, today));
    }
}
