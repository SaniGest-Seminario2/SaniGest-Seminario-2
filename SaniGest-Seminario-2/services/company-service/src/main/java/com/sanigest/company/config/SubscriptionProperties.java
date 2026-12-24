package com.sanigest.company.config;

import com.sanigest.company.enums.SubscriptionPlan;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneId;
import java.time.temporal.TemporalAmount;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.convert.DurationStyle;

/**
 * Suscripciones ({@code company.subscription.*}).
 *
 * @param period mes calendario ({@code P1M}) o una duración corta ({@code 10m}) para probar renovaciones
 */
@ConfigurationProperties("company.subscription")
public record SubscriptionProperties(
        @DefaultValue("30d") Duration trial,
        @DefaultValue("5d") Duration grace,
        @DefaultValue("P1M") String period,
        @DefaultValue("1d") Duration retryInterval,
        @DefaultValue("1500.00") BigDecimal basicPrice,
        @DefaultValue("3500.00") BigDecimal proPrice) {

    public static final String CURRENCY = "DOP";
    /** Los meses se cuentan en hora local: renovar "el día 15" es el 15 en República Dominicana. */
    private static final ZoneId ZONE = ZoneId.of("America/Santo_Domingo");

    public SubscriptionProperties {
        if (trial.isNegative() || grace.isNegative() || !retryInterval.isPositive()) {
            throw new IllegalArgumentException("company.subscription: duraciones no válidas");
        }
        if (basicPrice.signum() <= 0 || proPrice.signum() <= 0) {
            throw new IllegalArgumentException("company.subscription: los precios deben ser mayores que cero");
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

    private static TemporalAmount parse(String value) {
        return value.startsWith("P") && !value.contains("T") ? Period.parse(value) : DurationStyle.detectAndParse(value);
    }
}
