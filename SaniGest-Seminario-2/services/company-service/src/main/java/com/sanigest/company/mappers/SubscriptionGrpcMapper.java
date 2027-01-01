package com.sanigest.company.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.company.dtos.result.CheckoutResult;
import com.sanigest.company.dtos.view.SubscriptionView;
import com.sanigest.company.entity.SubscriptionCheckout;
import com.sanigest.company.enums.type.SubscriptionPlan;
import com.sanigest.contract.company.v1.ConfirmSubscriptionCheckoutResponse;
import com.sanigest.contract.company.v1.SubscriptionCheckoutResponse;
import com.sanigest.contract.company.v1.SubscriptionPayment;
import com.sanigest.contract.company.v1.SubscriptionPlanInfo;
import com.sanigest.contract.company.v1.SubscriptionResponse;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.Instant;
import java.util.UUID;

public final class SubscriptionGrpcMapper {

    private SubscriptionGrpcMapper() {}

    public static SubscriptionPlan plan(String value) {
        for (var plan : SubscriptionPlan.values()) {
            if (plan.name().equals(value)) return plan;
        }
        throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "plan: valueNotAllowedList(values=BASIC, PRO)");
    }

    public static UUID checkoutId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "checkoutId: invalidUuid");
        }
    }

    public static SubscriptionResponse toResponse(SubscriptionView subscriptionView) {
        var response = SubscriptionResponse.newBuilder().setCompanyId(subscriptionView.companyId())
            .setPlan(subscriptionView.plan().name())
            .setNextPlan(subscriptionView.nextPlan().name()).setStatus(subscriptionView.status().name())
            .setPeriodEnd(toTimestamp(subscriptionView.periodEnd()))
            .setGraceUntil(toTimestamp(subscriptionView.graceUntil())).setAutoRenew(subscriptionView.autoRenew())
            .setCardBrand(nullToEmpty(subscriptionView.cardBrand()))
            .setCardLast4(nullToEmpty(subscriptionView.cardLast4()))
            .setPaymentsAvailable(subscriptionView.paymentsAvailable()).setCurrency(subscriptionView.currency())
            .setActiveUsers(Math.toIntExact(subscriptionView.activeUsers()))
            .setAssistantQuestionsUsed(subscriptionView.assistantQuestions())
            .setUpgradePrice(subscriptionView.upgradePrice() == null ? "" : subscriptionView.upgradePrice()
                .toPlainString())
            .setComplimentary(subscriptionView.complimentary())
            .setSuspensionReason(nullToEmpty(subscriptionView.suspensionReason()));
        subscriptionView.prices().forEach((plan,
            price) -> response.addPlans(SubscriptionPlanInfo.newBuilder().setCode(plan.name())
            .setPrice(price.toPlainString()).setMaxUsers(plan.maxUsers())
            .setMaxInvoicesPerMonth(plan.maxInvoicesPerMonth())
            .setAssistantQuestionsPerMonth(plan.assistantQuestionsPerMonth())));
        subscriptionView.payments().forEach(subscriptionPayment -> response.addPayments(SubscriptionPayment.newBuilder()
            .setId(subscriptionPayment.getId().toString())
            .setPlan(subscriptionPayment.getPlan().name()).setAmount(subscriptionPayment.getAmount().toPlainString())
            .setCurrency(subscriptionPayment.getCurrency())
            .setApproved(subscriptionPayment.isApproved())
            .setDeclineReason(nullToEmpty(subscriptionPayment.getDeclineReason()))
            .setCreatedAt(toTimestamp(subscriptionPayment.getCreatedAt()))));
        return response.build();
    }

    public static SubscriptionCheckoutResponse toResponse(SubscriptionCheckout subscriptionCheckout) {
        return SubscriptionCheckoutResponse.newBuilder().setCheckoutId(subscriptionCheckout.getId().toString())
            .setPlan(subscriptionCheckout.getPlan().name())
            .setAmount(subscriptionCheckout.getAmount().toPlainString()).setCurrency(subscriptionCheckout.getCurrency())
            .setProvider(subscriptionCheckout.getProvider())
            .setExpiresAt(toTimestamp(subscriptionCheckout.getExpiresAt())).setUpgrade(subscriptionCheckout.isUpgrade())
            .build();
    }

    public static ConfirmSubscriptionCheckoutResponse toResponse(CheckoutResult checkoutResult) {
        return ConfirmSubscriptionCheckoutResponse.newBuilder().setApproved(checkoutResult.approved())
            .setDeclineReason(nullToEmpty(checkoutResult.declineReason()))
            .setSubscription(toResponse(checkoutResult.subscription())).build();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static Timestamp toTimestamp(Instant value) {
        return Timestamp.newBuilder().setSeconds(value.getEpochSecond()).setNanos(value.getNano()).build();
    }
}
