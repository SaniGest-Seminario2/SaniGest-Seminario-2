package com.sanigest.gateway.dtos;

/** Respuesta del pago a proveedor: el pago y el estado de la compra después de aplicarlo. */
public record RegisteredSupplierPaymentBody(PaymentBody payment, String balance, String paymentStatus,
    long purchaseVersion, String isrWithheld, String itbisWithheld, WithholdableBody withholdable) {}
