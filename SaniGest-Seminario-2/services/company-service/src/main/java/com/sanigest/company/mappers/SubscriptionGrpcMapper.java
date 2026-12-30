package com.sanigest.company.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.company.dtos.CheckoutResult;
import com.sanigest.company.dtos.SubscriptionView;
import com.sanigest.company.entity.SubscriptionCheckout;
import com.sanigest.company.enums.SubscriptionPlan;
import com.sanigest.contract.company.v1.ConfirmSubscriptionCheckoutResponse;
import com.sanigest.contract.company.v1.SubscriptionCheckoutResponse;
import com.sanigest.contract.company.v1.SubscriptionPayment;
import com.sanigest.contract.company.v1.SubscriptionPlanInfo;
import com.sanigest.contract.company.v1.SubscriptionResponse;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.Instant;
import java.util.UUID;

public final class SubscriptionGrpcMapper {

    private SubscriptionGrpcMapper() {}

    public static SubscriptionPlan plan(String value) {
        for (var plan : SubscriptionPlan.values()) {
            if (plan.name().equals(value)) return plan;
        }
        throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "plan: Valor no permitido. Valores: BASIC, PRO");
    }

    public static UUID checkoutId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "checkoutId: Debe ser un UUID válido");
        }
    }

    public static SubscriptionResponse toResponse(SubscriptionView v) {
        var response = SubscriptionResponse.newBuilder().setCompanyId(v.companyId()).setPlan(v.plan().name())
            .setNextPlan(v.nextPlan().name()).setStatus(v.status().name()).setPeriodEnd(timestamp(v.periodEnd()))
            .setGraceUntil(timestamp(v.graceUntil())).setAutoRenew(v.autoRenew()).setCardBrand(text(v.cardBrand()))
            .setCardLast4(text(v.cardLast4())).setPaymentsAvailable(v.paymentsAvailable()).setCurrency(v.currency())
            .setActiveUsers(Math.toIntExact(v.activeUsers())).setAssistantQuestionsUsed(v.assistantQuestions())
            .setUpgradePrice(v.upgradePrice() == null ? "" : v.upgradePrice().toPlainString())
            .setComplimentary(v.complimentary()).setSuspensionReason(text(v.suspensionReason()));
        v.prices().forEach((plan, price) -> response.addPlans(SubscriptionPlanInfo.newBuilder().setCode(plan.name())
            .setPrice(price.toPlainString()).setMaxUsers(plan.maxUsers())
            .setMaxInvoicesPerMonth(plan.maxInvoicesPerMonth())
            .setAssistantQuestionsPerMonth(plan.assistantQuestionsPerMonth())));
        v.payments().forEach(p -> response.addPayments(SubscriptionPayment.newBuilder().setId(p.getId().toString())
            .setPlan(p.getPlan().name()).setAmount(p.getAmount().toPlainString()).setCurrency(p.getCurrency())
            .setApproved(p.isApproved()).setDeclineReason(text(p.getDeclineReason()))
            .setCreatedAt(timestamp(p.getCreatedAt()))));
        return response.build();
    }

    public static SubscriptionCheckoutResponse toResponse(SubscriptionCheckout c) {
        return SubscriptionCheckoutResponse.newBuilder().setCheckoutId(c.getId().toString()).setPlan(c.getPlan().name())
            .setAmount(c.getAmount().toPlainString()).setCurrency(c.getCurrency()).setProvider(c.getProvider())
            .setExpiresAt(timestamp(c.getExpiresAt())).setUpgrade(c.isUpgrade()).build();
    }

    public static ConfirmSubscriptionCheckoutResponse toResponse(CheckoutResult r) {
        return ConfirmSubscriptionCheckoutResponse.newBuilder().setApproved(r.approved())
            .setDeclineReason(text(r.declineReason())).setSubscription(toResponse(r.subscription())).build();
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static Timestamp timestamp(Instant value) {
        return Timestamp.newBuilder().setSeconds(value.getEpochSecond()).setNanos(value.getNano()).build();
    }
}
