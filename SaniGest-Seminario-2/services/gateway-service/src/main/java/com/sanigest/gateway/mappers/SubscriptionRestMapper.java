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

    public static Subscription subscription(SubscriptionResponse s) {
        return new Subscription(s.getCompanyId(), s.getPlan(), s.getNextPlan(), s.getStatus(), instant(s.getPeriodEnd()),
            instant(s.getGraceUntil()), s.getAutoRenew(),
            s.getCardLast4().isEmpty() ? null : new Card(s.getCardBrand(), s.getCardLast4()), s.getPaymentsAvailable(),
            s.getCurrency(),
            s.getPlansList().stream().map(p -> new Plan(p.getCode(), p.getPrice(), p.getMaxUsers(),
                p.getMaxInvoicesPerMonth(), p.getAssistantQuestionsPerMonth())).toList(),
            s.getPaymentsList().stream().map(SubscriptionRestMapper::payment).toList(),
            s.getActiveUsers(), s.getAssistantQuestionsUsed(), blankToNull(s.getUpgradePrice()),
            s.getComplimentary(), blankToNull(s.getSuspensionReason()));
    }

    public static Checkout checkout(SubscriptionCheckoutResponse c) {
        return new Checkout(c.getCheckoutId(), c.getPlan(), c.getAmount(), c.getCurrency(), c.getProvider(),
            instant(c.getExpiresAt()), c.getUpgrade());
    }

    public static Confirmation confirmation(ConfirmSubscriptionCheckoutResponse c) {
        return new Confirmation(c.getApproved(), blankToNull(c.getDeclineReason()), subscription(c.getSubscription()));
    }

    static Payment payment(SubscriptionPayment p) {
        return new Payment(p.getId(), p.getPlan(), p.getAmount(), p.getCurrency(), p.getApproved(),
            blankToNull(p.getDeclineReason()), instant(p.getCreatedAt()));
    }

    static String blankToNull(String value) {
        return value.isBlank() ? null : value;
    }

    static String instant(Timestamp value) {
        return Instant.ofEpochSecond(value.getSeconds(), value.getNanos()).toString();
    }
}
