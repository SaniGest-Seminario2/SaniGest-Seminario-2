package com.sanigest.gateway.dtos.purchase;

import com.sanigest.contract.purchasing.v1.PurchasePaymentStatus;
import com.sanigest.contract.purchasing.v1.PurchaseStatus;
import com.sanigest.contract.purchasing.v1.PurchaseType;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/** Row of the list of purchases and expenses; {@code lineCount} is 0 in expenses. */
public record PurchaseListItemBody(
    String id,
    String number,
    String concept,
    int lineCount,
    String supplierId,
    String supplierName,
    String documentDate,
    @AllowedValues(of = PurchaseType.class) String type,
    String total,
    String credited,
    String debited,
    String balance,
    @AllowedValues(of = PurchasePaymentStatus.class) @Nullable String paymentStatus,
    @AllowedValues(of = PurchaseStatus.class) String status
) {}
