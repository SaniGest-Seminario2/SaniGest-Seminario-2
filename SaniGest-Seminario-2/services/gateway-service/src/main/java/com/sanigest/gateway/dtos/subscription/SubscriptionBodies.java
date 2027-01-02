package com.sanigest.gateway.dtos.subscription;

import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** REST bodies of the subscription. Money travels as decimal text and dates in ISO-8601 UTC. */
public final class SubscriptionBodies {

    private SubscriptionBodies() {}

    public record Plan(
        @AllowedValues({"BASIC", "PRO"}) String code,
        String price,
        int maxUsers,
        int maxInvoicesPerMonth,
        int assistantQuestionsPerMonth
    ) {}

    public record Payment(
        String id,
        @AllowedValues({"BASIC", "PRO"}) String plan,
        String amount,
        String currency,
        boolean approved,
        @Nullable String declineReason,
        String createdAt
    ) {}

    public record Card(String brand, String last4) {}

    /**
     * {@code card} is {@code null} if there is no saved card; {@code upgradePrice}, if it is not possible to move to
     * Pro now. {@code activeUsers} and {@code assistantQuestionsUsed} (current month) are the plan's usage.
     * {@code complimentary}: Pro by courtesy of SaniGest, it neither expires nor is charged. {@code suspensionReason}:
     * why SaniGest suspended it, or {@code null}.
     */
    public record Subscription(
        long companyId,
        @AllowedValues({"BASIC", "PRO"}) String plan,
        @AllowedValues({"BASIC", "PRO"}) String nextPlan,
        @AllowedValues({"TRIAL", "ACTIVE", "PAST_DUE", "READ_ONLY", "CANCELED", "SUSPENDED"}) String status,
        String periodEnd,
        String graceUntil,
        boolean autoRenew,
        @Nullable Card card,
        boolean paymentsAvailable,
        String currency,
        List<Plan> plans,
        List<Payment> payments,
        int activeUsers,
        int assistantQuestionsUsed,
        @Nullable String upgradePrice,
        boolean complimentary,
        @Nullable String suspensionReason
    ) {}

    public record Checkout(
        String checkoutId,
        @AllowedValues({"BASIC", "PRO"}) String plan,
        String amount,
        String currency,
        String provider,
        String expiresAt,
        boolean upgrade
    ) {}

    public record Confirmation(boolean approved, @Nullable String declineReason, Subscription subscription) {}
}
