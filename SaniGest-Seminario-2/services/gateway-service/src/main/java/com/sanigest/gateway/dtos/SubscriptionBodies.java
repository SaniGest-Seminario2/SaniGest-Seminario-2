package com.sanigest.gateway.dtos;

import java.util.List;

/** Cuerpos REST de la suscripción. El dinero viaja como texto decimal y las fechas en ISO-8601 UTC. */
public final class SubscriptionBodies {

    private SubscriptionBodies() {}

    public record Plan(String code, String price, int maxUsers, int maxInvoicesPerMonth, int assistantQuestionsPerMonth) {}

    public record Payment(String id, String plan, String amount, String currency, boolean approved, String declineReason,
                          String createdAt) {}

    public record Card(String brand, String last4) {}

    /** {@code card} es {@code null} si no hay tarjeta guardada. */
    public record Subscription(long companyId, String plan, String nextPlan, String status, String periodEnd,
                               String graceUntil, boolean autoRenew, Card card, boolean paymentsAvailable, String currency,
                               List<Plan> plans, List<Payment> payments) {}

    public record Checkout(String checkoutId, String plan, String amount, String currency, String provider,
                           String expiresAt) {}

    public record Confirmation(boolean approved, String declineReason, Subscription subscription) {}
}
