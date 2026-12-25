package com.sanigest.company.config;

import com.sanigest.company.enums.SubscriptionPlan;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.time.temporal.TemporalAmount;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.convert.DurationStyle;

/**
 * Suscripciones ({@code company.subscription.*}).
 *
 * @param period   mes calendario ({@code P1M}) o una duración corta ({@code 10m}) para probar renovaciones
 * @param reminder cuánto antes se avisa que termina la prueba o un plan que no se renovará
 * @param supportEmail correo de SaniGest que recibe los mensajes de las empresas
 */
@ConfigurationProperties("company.subscription")
public record SubscriptionProperties(
        @DefaultValue("30d") Duration trial,
        @DefaultValue("5d") Duration grace,
        @DefaultValue("P1M") String period,
        @DefaultValue("1d") Duration retryInterval,
        @DefaultValue("3d") Duration reminder,
        @DefaultValue("1500.00") BigDecimal basicPrice,
        @DefaultValue("3500.00") BigDecimal proPrice,
        @DefaultValue("soporte@sanigest.local") String supportEmail) {

    public static final String CURRENCY = "DOP";
    /** Los meses se cuentan en hora local: renovar "el día 15" es el 15 en República Dominicana. */
    private static final ZoneId ZONE = ZoneId.of("America/Santo_Domingo");

    public SubscriptionProperties {
        if (trial.isNegative() || grace.isNegative() || reminder.isNegative() || !retryInterval.isPositive()) {
            throw new IllegalArgumentException("company.subscription: duraciones no válidas");
        }
        if (basicPrice.signum() <= 0 || proPrice.signum() <= 0) {
            throw new IllegalArgumentException("company.subscription: los precios deben ser mayores que cero");
        }
        if (proPrice.compareTo(basicPrice) <= 0) {
            throw new IllegalArgumentException("company.subscription: el plan Pro debe costar más que el Básico");
        }
        if (supportEmail.isBlank()) {
            throw new IllegalArgumentException("company.subscription.support-email es obligatorio");
        }
        basicPrice = basicPrice.setScale(2, RoundingMode.UNNECESSARY);
        proPrice = proPrice.setScale(2, RoundingMode.UNNECESSARY);
        if (!Instant.EPOCH.atZone(ZONE).plus(parse(period)).toInstant().isAfter(Instant.EPOCH)) {
            throw new IllegalArgumentException("company.subscription.period debe ser mayor que cero");
        }
    }

    public BigDecimal priceOf(SubscriptionPlan plan) {
        return switch (plan) {
            case BASIC -> basicPrice;
            case PRO -> proPrice;
        };
    }

    public Instant endOfPeriod(Instant start) {
        return start.atZone(ZONE).plus(parse(period)).toInstant();
    }

    /**
     * Lo que cuesta pasar ahora de Básico a Pro: la diferencia de precio por la parte del mes que queda. Si quedan más de
     * un mes (días de prueba conservados), se cobra como máximo uno.
     */
    public BigDecimal upgradePrice(Instant now, Instant periodEnd) {
        Instant start = periodEnd.atZone(ZONE).minus(parse(period)).toInstant();
        var total = BigDecimal.valueOf(Duration.between(start, periodEnd).toMillis());
        var left = BigDecimal.valueOf(Duration.between(now, periodEnd).toMillis()).min(total);
        return proPrice.subtract(basicPrice).multiply(left).divide(total, 2, RoundingMode.CEILING);
    }

    /** Primer día del mes calendario local: los límites mensuales se renuevan con él. */
    public static LocalDate today(Instant now) {
        return LocalDate.ofInstant(now, ZONE);
    }

    /** Último segundo de ese día. */
    public static Instant endOf(LocalDate day) {
        return day.plusDays(1).atStartOfDay(ZONE).toInstant().minusSeconds(1);
    }

    public static LocalDate month(Instant now) {
        return LocalDate.ofInstant(now, ZONE).withDayOfMonth(1);
    }

    private static TemporalAmount parse(String value) {
        return value.startsWith("P") && !value.contains("T") ? Period.parse(value) : DurationStyle.detectAndParse(value);
    }
}
