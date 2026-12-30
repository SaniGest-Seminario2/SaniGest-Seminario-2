package com.sanigest.company.dtos;

import com.sanigest.company.entity.SubscriptionPayment;
import com.sanigest.company.enums.SubscriptionPlan;
import com.sanigest.company.enums.SubscriptionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Subscription as the company sees it. It never includes the card's token. {@code upgradePrice} is {@code null} if it cannot upgrade the plan now. */
public record SubscriptionView(Long companyId, SubscriptionPlan plan, SubscriptionPlan nextPlan,
                               SubscriptionStatus status, Instant periodEnd, Instant graceUntil, boolean autoRenew,
                               String cardBrand, String cardLast4, boolean paymentsAvailable, String currency,
                               Map<SubscriptionPlan, BigDecimal> prices, List<SubscriptionPayment> payments,
                               long activeUsers, int assistantQuestions, BigDecimal upgradePrice,
                               boolean complimentary, String suspensionReason) {}
