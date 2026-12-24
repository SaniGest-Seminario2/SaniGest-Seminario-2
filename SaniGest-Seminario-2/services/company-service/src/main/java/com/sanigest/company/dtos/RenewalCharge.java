package com.sanigest.company.dtos;

import com.sanigest.company.enums.SubscriptionPlan;

import java.math.BigDecimal;

/** Cobro automático pendiente. {@code idempotencyKey} es la misma para cada instancia que intente este cobro. */
public record RenewalCharge(Long companyId, SubscriptionPlan plan, BigDecimal amount, String cardToken,
                            int failedRenewals, String idempotencyKey) {
    @Override
    public String toString() {
        return "RenewalCharge[companyId=" + companyId + ", plan=" + plan + "]";
    }
}
