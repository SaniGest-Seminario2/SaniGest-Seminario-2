package com.sanigest.billing.entity;

import com.sanigest.billing.enums.ProductType;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Línea de una factura: un producto o servicio del catálogo. {@code productName} y {@code productType} son los del
 * catálogo al guardar: no cambian si luego se editan allí. {@code itbisExempt} distingue "exento" de "gravado a tasa 0"
 * (mismo importe; importa en los reportes fiscales 606/607). Los importes los calcula el servicio.
 */
@Embeddable
public class InvoiceLine {

    @Column(name = "product_id", nullable = false)
    private UUID productId;

    @Column(name = "product_name", nullable = false, length = 200)
    private String productName;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_type", nullable = false, length = 20)
    private ProductType productType;

    @Column(nullable = false, precision = 18, scale = 4)
    private BigDecimal quantity;

    @Column(name = "unit_price", nullable = false, precision = 18, scale = 2)
    private BigDecimal unitPrice;

    @Column(name = "discount_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal discountPercent;

    @Column(name = "itbis_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal itbisRate;

    @Column(name = "itbis_exempt", nullable = false)
    private boolean itbisExempt;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal subtotal;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal discount;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal itbis;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal total;

    protected InvoiceLine() {}

    InvoiceLine(UUID productId, String productName, ProductType productType, BigDecimal quantity,
            BigDecimal unitPrice, BigDecimal discountPercent, BigDecimal itbisRate, boolean itbisExempt,
            BigDecimal subtotal, BigDecimal discount, BigDecimal itbis, BigDecimal total) {
        this.productId = productId;
        this.productName = productName;
        this.productType = productType;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
        this.discountPercent = discountPercent;
        this.itbisRate = itbisRate;
        this.itbisExempt = itbisExempt;
        this.subtotal = subtotal;
        this.discount = discount;
        this.itbis = itbis;
        this.total = total;
    }

    public UUID getProductId() { return productId; }
    public String getProductName() { return productName; }
    public ProductType getProductType() { return productType; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public BigDecimal getDiscountPercent() { return discountPercent; }
    public BigDecimal getItbisRate() { return itbisRate; }
    public boolean isItbisExempt() { return itbisExempt; }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getDiscount() { return discount; }
    public BigDecimal getItbis() { return itbis; }
    public BigDecimal getTotal() { return total; }
}
