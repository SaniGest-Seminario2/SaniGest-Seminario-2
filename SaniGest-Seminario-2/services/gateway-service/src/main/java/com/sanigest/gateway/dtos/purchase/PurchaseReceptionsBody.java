package com.sanigest.gateway.dtos.purchase;

import com.sanigest.contract.purchasing.v1.ReceptionStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

/** A purchase's receipts of goods and what is pending per product, as the frontend sees them. */
public record PurchaseReceptionsBody(
    String purchaseId,
    @AllowedValues(of = ReceptionStatus.class) String receptionStatus,
    long purchaseVersion,
    List<Product> products,
    List<ReceptionBody> receptions
) {

    /** The product's quantities in the whole purchase. */
    public record Product(String productId, String productName, String ordered, String received, String pending) {}
}
