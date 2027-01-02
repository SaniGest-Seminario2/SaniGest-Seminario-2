package com.sanigest.gateway.dtos.payable;

import com.sanigest.contract.purchasing.v1.PurchasePaymentStatus;
import com.sanigest.gateway.dtos.receivable.PaymentBody;
import com.sanigest.gateway.dtos.receivable.WithholdableBody;
import com.sanigest.gateway.openapi.AllowedValues;

/** Response of the supplier payment: the payment and the purchase's status after applying it. */
public record RegisteredSupplierPaymentBody(
    PaymentBody payment,
    String balance,
    @AllowedValues(of = PurchasePaymentStatus.class) String paymentStatus,
    long purchaseVersion,
    String isrWithheld,
    String itbisWithheld,
    WithholdableBody withholdable
) {}
