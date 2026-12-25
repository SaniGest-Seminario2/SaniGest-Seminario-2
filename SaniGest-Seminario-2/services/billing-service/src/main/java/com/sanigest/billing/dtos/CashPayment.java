package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.PaymentMethod;

import java.util.UUID;

/**
 * Cómo se cobró una factura de contado. Los tres valores son {@code null} a crédito; en un borrador, los que aún no se
 * hayan elegido.
 */
public record CashPayment(PaymentMethod method, UUID accountId, String reference) {

    public static final CashPayment NONE = new CashPayment(null, null, null);

    /** Sin la referencia. */
    @Override
    public String toString() {
        return "CashPayment[method=" + method + "]";
    }
}
