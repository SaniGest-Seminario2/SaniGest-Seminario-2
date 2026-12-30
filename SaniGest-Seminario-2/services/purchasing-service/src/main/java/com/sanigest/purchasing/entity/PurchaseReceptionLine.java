package com.sanigest.purchasing.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/** Quantity received of a product. The name is the one the purchase stored. */
@Embeddable
public class PurchaseReceptionLine {

    @Column(name = "product_id", nullable = false)
    private UUID productId;

    @Column(name = "product_name", nullable = false, length = 200)
    private String productName;

    @Column(nullable = false, precision = 18, scale = 4)
    private BigDecimal quantity;

    protected PurchaseReceptionLine() {}

    public PurchaseReceptionLine(UUID productId, String productName, BigDecimal quantity) {
        this.productId = Objects.requireNonNull(productId, "productId");
        this.productName = Objects.requireNonNull(productName, "productName");
        this.quantity = Objects.requireNonNull(quantity, "quantity");
    }

    public UUID getProductId() { return productId; }
    public String getProductName() { return productName; }
    public BigDecimal getQuantity() { return quantity; }
}
