package com.sanigest.company.config.properties;

import com.sanigest.company.enums.type.SubscriptionPlan;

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
 * Subscriptions ({@code company.subscription.*}).
 *
 * @param period   calendar month ({@code P1M}) or a short duration ({@code 10m}) to test renewals
 * @param reminder how long before to warn that the trial, or a plan that will not renew, is ending
 * @param supportEmail SaniGest email address that receives the companies' messages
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
    /** Months are counted in local time: renewing "on the 15th" is the 15th in the Dominican Republic. */
    private static final ZoneId ZONE = ZoneId.of("America/Santo_Domingo");

    public SubscriptionProperties {
        if (trial.isNegative() || grace.isNegative() || reminder.isNegative() || !retryInterval.isPositive()) {
            throw new IllegalArgumentException("company.subscription: invalid durations");
        }
        if (basicPrice.signum() <= 0 || proPrice.signum() <= 0) {
            throw new IllegalArgumentException("company.subscription: prices must be greater than zero");
        }
        if (proPrice.compareTo(basicPrice) <= 0) {
            throw new IllegalArgumentException("company.subscription: the Pro plan must cost more than the Basic one");
        }
        if (supportEmail.isBlank()) {
            throw new IllegalArgumentException("company.subscription.support-email is required");
        }
        basicPrice = basicPrice.setScale(2, RoundingMode.UNNECESSARY);
        proPrice = proPrice.setScale(2, RoundingMode.UNNECESSARY);
        if (!Instant.EPOCH.atZone(ZONE).plus(parse(period)).toInstant().isAfter(Instant.EPOCH)) {
            throw new IllegalArgumentException("company.subscription.period must be greater than zero");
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
     * What it costs to move now from Básico to Pro: the price difference for the part of the month that is left. If more
     * than a month is left (trial days kept), at most one is charged.
     */
    public BigDecimal upgradePrice(Instant now, Instant periodEnd) {
        Instant start = periodEnd.atZone(ZONE).minus(parse(period)).toInstant();
        var total = BigDecimal.valueOf(Duration.between(start, periodEnd).toMillis());
        var left = BigDecimal.valueOf(Duration.between(now, periodEnd).toMillis()).min(total);
        return proPrice.subtract(basicPrice).multiply(left).divide(total, 2, RoundingMode.CEILING);
    }

    /** First day of the local calendar month: the monthly limits renew with it. */
    public static LocalDate today(Instant now) {
        return LocalDate.ofInstant(now, ZONE);
    }

    /** Last second of that day. */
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
