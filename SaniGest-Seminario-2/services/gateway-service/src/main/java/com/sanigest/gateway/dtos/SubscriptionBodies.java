package com.sanigest.gateway.dtos;

import java.util.List;

/** Cuerpos REST de la suscripción. El dinero viaja como texto decimal y las fechas en ISO-8601 UTC. */
public final class SubscriptionBodies {

    private SubscriptionBodies() {}

    public record Plan(String code, String price, int maxUsers, int maxInvoicesPerMonth, int assistantQuestionsPerMonth) {}

    public record Payment(String id, String plan, String amount, String currency, boolean approved, String declineReason,
                          String createdAt) {}

    public record Card(String brand, String last4) {}

    /**
     * {@code card} es {@code null} si no hay tarjeta guardada; {@code upgradePrice}, si no se puede pasar ahora a Pro.
     * {@code activeUsers} y {@code assistantQuestionsUsed} (mes en curso) son el consumo del plan.
     * {@code complimentary}: Pro por cortesía de SaniGest, no vence ni se cobra. {@code suspensionReason}:
     * por qué la suspendió SaniGest, o {@code null}.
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
