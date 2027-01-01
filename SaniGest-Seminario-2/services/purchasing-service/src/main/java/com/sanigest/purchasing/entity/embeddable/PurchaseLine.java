package com.sanigest.purchasing.entity.embeddable;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Line of a purchase (catalog product) or of an asset (free description). {@code productName} is the product's name
 * when saved: it does not change if it is later renamed in the catalog. The service calculates the amounts.
 */
@Embeddable
public class PurchaseLine {

    @Column(name = "product_id")
    private UUID productId;

    @Column(name = "product_name", length = 200)
    private String productName;

    /** The catalog's category when saved; {@code null} without one and in lines from before it was stored. */
    @Column(name = "category_id")
    private UUID categoryId;

    @Column(length = 200)
    private String description;

    @Column(nullable = false, precision = 18, scale = 4)
    private BigDecimal quantity;

    @Column(name = "unit_cost", nullable = false, precision = 18, scale = 2)
    private BigDecimal unitCost;

    @Column(name = "discount_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal discountPercent;

    @Column(name = "itbis_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal itbisRate;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal subtotal;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal discount;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal itbis;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal total;

    protected PurchaseLine() {}

    public PurchaseLine(UUID productId, String productName, UUID categoryId, String description, BigDecimal quantity,
            BigDecimal unitCost, BigDecimal discountPercent, BigDecimal itbisRate, BigDecimal subtotal, BigDecimal discount,
            BigDecimal itbis, BigDecimal total) {
        this.productId = productId;
        this.productName = productName;
        this.categoryId = categoryId;
        this.description = description;
        this.quantity = quantity;
        this.unitCost = unitCost;
        this.discountPercent = discountPercent;
        this.itbisRate = itbisRate;
        this.subtotal = subtotal;
        this.discount = discount;
        this.itbis = itbis;
        this.total = total;
    }

    public UUID getProductId() { return productId; }
    public String getProductName() { return productName; }
    public UUID getCategoryId() { return categoryId; }
    public String getDescription() { return description; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getUnitCost() { return unitCost; }
    public BigDecimal getDiscountPercent() { return discountPercent; }
    public BigDecimal getItbisRate() { return itbisRate; }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getDiscount() { return discount; }
    public BigDecimal getItbis() { return itbis; }
    public BigDecimal getTotal() { return total; }

    /** Product name or asset description. */
    public String label() {
        return productName != null ? productName : description;
    }
}
