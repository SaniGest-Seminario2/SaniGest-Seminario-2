package com.sanigest.gateway.dtos;

import com.sanigest.contract.purchasing.v1.PurchasePaymentStatus;
import com.sanigest.gateway.openapi.Values;

/** Response of the supplier payment: the payment and the purchase's status after applying it. */
public record RegisteredSupplierPaymentBody(
    PaymentBody payment,
    String balance,
    @Values(of = PurchasePaymentStatus.class) String paymentStatus,
    long purchaseVersion,
    String isrWithheld,
    String itbisWithheld,
    WithholdableBody withholdable
) {}
