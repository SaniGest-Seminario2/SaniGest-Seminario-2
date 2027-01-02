package com.sanigest.billing.dtos.command;

import com.sanigest.billing.enums.type.PaymentMethod;

import java.util.UUID;

/**
 * How a cash invoice was collected. All three values are {@code null} on credit; in a draft, those not chosen yet.
 */
public record CashPayment(PaymentMethod method, UUID accountId, String reference) {

    public static final CashPayment NONE = new CashPayment(null, null, null);

    /** Without the reference. */
    @Override
    public String toString() {
        return "CashPayment[method=" + method + "]";
    }
}
