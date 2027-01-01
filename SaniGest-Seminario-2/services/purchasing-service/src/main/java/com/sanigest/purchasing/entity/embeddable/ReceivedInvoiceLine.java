package com.sanigest.purchasing.entity.embeddable;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;
import java.util.Objects;

/** Line exactly as the supplier sent it. */
@Embeddable
public class ReceivedInvoiceLine {

    @Column(nullable = false, length = 1000)
    private String description;

    @Column(nullable = false, precision = 18, scale = 4)
    private BigDecimal quantity;

    @Column(name = "unit_price", nullable = false, precision = 18, scale = 2)
    private BigDecimal unitPrice;

    @Column(name = "discount_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal discountPercent;

    @Column(name = "itbis_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal itbisRate;

    /** With discount and ITBIS. */
    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal total;

    protected ReceivedInvoiceLine() {}

    public ReceivedInvoiceLine(String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal discountPercent,
            BigDecimal itbisRate, BigDecimal total) {
        this.description = Objects.requireNonNull(description, "description");
        this.quantity = Objects.requireNonNull(quantity, "quantity");
        this.unitPrice = Objects.requireNonNull(unitPrice, "unitPrice");
        this.discountPercent = Objects.requireNonNull(discountPercent, "discountPercent");
        this.itbisRate = Objects.requireNonNull(itbisRate, "itbisRate");
        this.total = Objects.requireNonNull(total, "total");
    }

    public String getDescription() { return description; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public BigDecimal getDiscountPercent() { return discountPercent; }
    public BigDecimal getItbisRate() { return itbisRate; }
    public BigDecimal getTotal() { return total; }
}
