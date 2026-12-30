package com.sanigest.gateway.dtos;

/** Response of the supplier payment: the payment and the purchase's status after applying it. */
public record RegisteredSupplierPaymentBody(PaymentBody payment, String balance, String paymentStatus,
    long purchaseVersion, String isrWithheld, String itbisWithheld, WithholdableBody withholdable) {}
