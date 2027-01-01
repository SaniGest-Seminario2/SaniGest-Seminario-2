package com.sanigest.purchasing.entity.embeddable;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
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

    @Column(length = 60)
    private String lot;

    @Column(name = "expires_on")
    private LocalDate expiresOn;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false)
    private String[] serials = {};

    protected PurchaseReceptionLine() {}

    public PurchaseReceptionLine(UUID productId, String productName, BigDecimal quantity) {
        this.productId = Objects.requireNonNull(productId, "productId");
        this.productName = Objects.requireNonNull(productName, "productName");
        this.quantity = Objects.requireNonNull(quantity, "quantity");
    }

    public PurchaseReceptionLine(UUID productId, String productName, BigDecimal quantity, String lot, LocalDate expiresOn) {
        this(productId, productName, quantity);
        this.lot = lot;
        this.expiresOn = expiresOn;
    }

    public PurchaseReceptionLine withSerials(List<String> chosen) {
        serials = chosen.toArray(String[]::new);
        return this;
    }

    public UUID getProductId() { return productId; }
    public String getProductName() { return productName; }
    public BigDecimal getQuantity() { return quantity; }
    /** {@code null} if the product is not controlled by lot, and in a supplier note. */
    public String getLot() { return lot; }
    public LocalDate getExpiresOn() { return expiresOn; }
    /** One for each unit; empty without them. */
    public List<String> getSerials() { return List.of(serials); }
}
