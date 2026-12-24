package com.sanigest.gateway.dtos;

import java.util.List;

/** Recepciones de una compra y lo pendiente por producto, tal como las ve el frontend. */
public record PurchaseReceptionsBody(String purchaseId, String receptionStatus, long purchaseVersion,
        List<Product> products, List<ReceptionBody> receptions) {

    /** Cantidades del producto en toda la compra. */
    public record Product(String productId, String productName, String ordered, String received, String pending) {}
}
