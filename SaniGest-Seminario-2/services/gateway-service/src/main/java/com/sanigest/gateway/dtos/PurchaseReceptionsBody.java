package com.sanigest.gateway.dtos;

import java.util.List;

/** A purchase's receipts of goods and what is pending per product, as the frontend sees them. */
public record PurchaseReceptionsBody(String purchaseId, String receptionStatus, long purchaseVersion,
        List<Product> products, List<ReceptionBody> receptions) {

    /** The product's quantities in the whole purchase. */
    public record Product(String productId, String productName, String ordered, String received, String pending) {}
}
