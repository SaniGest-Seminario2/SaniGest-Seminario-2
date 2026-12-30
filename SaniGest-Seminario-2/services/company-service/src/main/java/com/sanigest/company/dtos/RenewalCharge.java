package com.sanigest.company.dtos;

import com.sanigest.company.enums.SubscriptionPlan;

import java.math.BigDecimal;

/** Pending automatic charge. {@code idempotencyKey} is the same for every instance that attempts this charge. */
public record RenewalCharge(Long companyId, SubscriptionPlan plan, BigDecimal amount, String cardToken,
                            int failedRenewals, String idempotencyKey) {
    @Override
    public String toString() {
        return "RenewalCharge[companyId=" + companyId + ", plan=" + plan + "]";
    }
}
