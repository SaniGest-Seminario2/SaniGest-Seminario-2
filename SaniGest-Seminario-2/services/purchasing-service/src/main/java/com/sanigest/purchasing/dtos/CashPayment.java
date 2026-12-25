package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.SupplierPaymentMethod;

import java.util.UUID;

/**
 * Cómo se pagó un registro de contado. Los tres valores son {@code null} a crédito; en un borrador, los que aún no se
 * hayan elegido. {@code accountId} es una cuenta de dinero de Billing Service: aquí no se comprueba.
 */
public record CashPayment(SupplierPaymentMethod method, UUID accountId, String reference) {

    public static final CashPayment NONE = new CashPayment(null, null, null);

    /** Sin la referencia. */
    @Override
    public String toString() {
        return "CashPayment[method=" + method + "]";
    }
}
