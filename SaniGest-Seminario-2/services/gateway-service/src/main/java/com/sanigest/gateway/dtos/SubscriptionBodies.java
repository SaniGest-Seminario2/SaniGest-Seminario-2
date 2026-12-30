package com.sanigest.gateway.dtos;

import java.util.List;

/** REST bodies of the subscription. Money travels as decimal text and dates in ISO-8601 UTC. */
public final class SubscriptionBodies {

    private SubscriptionBodies() {}

    public record Plan(String code, String price, int maxUsers, int maxInvoicesPerMonth, int assistantQuestionsPerMonth) {}

    public record Payment(String id, String plan, String amount, String currency, boolean approved, String declineReason,
                          String createdAt) {}

    public record Card(String brand, String last4) {}

    /**
     * {@code card} is {@code null} if there is no saved card; {@code upgradePrice}, if it is not possible to move to
     * Pro now. {@code activeUsers} and {@code assistantQuestionsUsed} (current month) are the plan's usage.
     * {@code complimentary}: Pro by courtesy of SaniGest, it neither expires nor is charged. {@code suspensionReason}:
     * why SaniGest suspended it, or {@code null}.
     */
    public record Subscription(long companyId, String plan, String nextPlan, String status, String periodEnd,
                               String graceUntil, boolean autoRenew, Card card, boolean paymentsAvailable, String currency,
                               List<Plan> plans, List<Payment> payments, int activeUsers,
                               int assistantQuestionsUsed, String upgradePrice, boolean complimentary,
                               String suspensionReason) {}

    public record Checkout(String checkoutId, String plan, String amount, String currency, String provider,
                           String expiresAt, boolean upgrade) {}

    public record Confirmation(boolean approved, String declineReason, Subscription subscription) {}
}
