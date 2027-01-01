package com.sanigest.purchasing.dtos.command;

import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;

import java.util.UUID;

/**
 * How a cash record was paid. The three values are {@code null} on credit; in a draft, the ones not chosen yet.
 * {@code accountId} is a Billing Service money account: it is not checked here.
 */
public record CashPayment(SupplierPaymentMethod method, UUID accountId, String reference) {

    public static final CashPayment NONE = new CashPayment(null, null, null);

    /** Without the reference. */
    @Override
    public String toString() {
        return "CashPayment[method=" + method + "]";
    }
}
