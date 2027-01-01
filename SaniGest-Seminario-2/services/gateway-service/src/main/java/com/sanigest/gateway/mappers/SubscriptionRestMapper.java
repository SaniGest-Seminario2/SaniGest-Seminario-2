package com.sanigest.gateway.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.company.v1.ConfirmSubscriptionCheckoutResponse;
import com.sanigest.contract.company.v1.SubscriptionCheckoutResponse;
import com.sanigest.contract.company.v1.SubscriptionPayment;
import com.sanigest.contract.company.v1.SubscriptionResponse;
import com.sanigest.gateway.dtos.SubscriptionBodies.Card;
import com.sanigest.gateway.dtos.SubscriptionBodies.Checkout;
import com.sanigest.gateway.dtos.SubscriptionBodies.Confirmation;
import com.sanigest.gateway.dtos.SubscriptionBodies.Payment;
import com.sanigest.gateway.dtos.SubscriptionBodies.Plan;
import com.sanigest.gateway.dtos.SubscriptionBodies.Subscription;

import java.time.Instant;

public final class SubscriptionRestMapper {

    private SubscriptionRestMapper() {}

    public static Subscription toSubscription(SubscriptionResponse response) {
        return new Subscription(response.getCompanyId(), response.getPlan(), response.getNextPlan(),
            response.getStatus(), formatInstant(response.getPeriodEnd()),
            formatInstant(response.getGraceUntil()), response.getAutoRenew(),
            response.getCardLast4().isEmpty() ? null : new Card(response.getCardBrand(), response.getCardLast4()),
            response.getPaymentsAvailable(),
            response.getCurrency(),
            response.getPlansList().stream()
            .map(subscriptionPlanInfo -> new Plan(subscriptionPlanInfo.getCode(), subscriptionPlanInfo.getPrice(),
                subscriptionPlanInfo.getMaxUsers(),
                subscriptionPlanInfo.getMaxInvoicesPerMonth(), subscriptionPlanInfo.getAssistantQuestionsPerMonth()))
                .toList(),
            response.getPaymentsList().stream().map(SubscriptionRestMapper::toPayment).toList(),
            response.getActiveUsers(), response.getAssistantQuestionsUsed(), blankToNull(response.getUpgradePrice()),
            response.getComplimentary(), blankToNull(response.getSuspensionReason()));
    }

    public static Checkout toCheckout(SubscriptionCheckoutResponse response) {
        return new Checkout(response.getCheckoutId(), response.getPlan(), response.getAmount(), response.getCurrency(),
            response.getProvider(),
            formatInstant(response.getExpiresAt()), response.getUpgrade());
    }

    public static Confirmation toConfirmation(ConfirmSubscriptionCheckoutResponse response) {
        return new Confirmation(response.getApproved(), blankToNull(response.getDeclineReason()),
            toSubscription(response.getSubscription()));
    }

    static Payment toPayment(SubscriptionPayment subscriptionPayment) {
        return new Payment(subscriptionPayment.getId(), subscriptionPayment.getPlan(), subscriptionPayment.getAmount(),
            subscriptionPayment.getCurrency(), subscriptionPayment.getApproved(),
            blankToNull(subscriptionPayment.getDeclineReason()), formatInstant(subscriptionPayment.getCreatedAt()));
    }

    static String blankToNull(String value) {
        return value.isBlank() ? null : value;
    }

    static String formatInstant(Timestamp value) {
        return Instant.ofEpochSecond(value.getSeconds(), value.getNanos()).toString();
    }
}
