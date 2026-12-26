package com.sanigest.billing.entity;

import com.sanigest.billing.dtos.CatalogItem;
import com.sanigest.billing.dtos.InvoiceLineCommand;
import com.sanigest.billing.enums.ProductType;
import com.sanigest.billing.policy.InvoiceCalculator;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Línea de una factura, cotización o factura recurrente: un producto o servicio del catálogo. {@code productName} y
 * {@code productType} son los del catálogo al guardar: no cambian si luego se editan allí. {@code itbisExempt} distingue "exento" de "gravado a tasa 0"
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

    /** Unidad de medida del catálogo al guardar; {@code null} en las líneas anteriores a guardarla. */
    @Column(length = 20)
    private String unit;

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

    InvoiceLine(UUID productId, String productName, ProductType productType, String unit,
            BigDecimal quantity, BigDecimal unitPrice, BigDecimal discountPercent, BigDecimal itbisRate, boolean itbisExempt,
            BigDecimal subtotal, BigDecimal discount, BigDecimal itbis, BigDecimal total) {
        this.productId = productId;
        this.productName = productName;
        this.productType = productType;
        this.unit = unit;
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

    /** Línea ya validada de una factura o cotización, con los datos del artículo que se guardan. */
    static InvoiceLine of(InvoiceLineCommand line, CatalogItem item) {
        Objects.requireNonNull(item, "product");
        var amounts = InvoiceCalculator.line(line.quantity(), line.unitPrice(), line.discountPercent(), line.itbisRate());
        return new InvoiceLine(line.productId(), item.name(), item.type(), item.unit(), line.quantity(),
            InvoiceCalculator.round2(line.unitPrice()), InvoiceCalculator.round2(line.discountPercent()),
            InvoiceCalculator.round2(line.itbisRate()), line.itbisExempt(), amounts.subtotal(), amounts.discount(),
            amounts.itbis(), amounts.total());
    }

    /** Precio de cada producto. Uno repetido lleva el mismo en todas sus líneas: el que tenía al guardar. */
    public static Map<UUID, BigDecimal> prices(List<InvoiceLine> lines) {
        return lines.stream().collect(Collectors.toMap(l -> l.productId, l -> l.unitPrice, (first, same) -> first));
    }

    static InvoiceCalculator.Amounts sum(List<InvoiceLine> lines) {
        return InvoiceCalculator.sum(lines.stream()
            .map(l -> new InvoiceCalculator.Amounts(l.subtotal, l.discount, l.itbis, l.total)).toList());
    }

    /**
     * La parte de esta línea que acredita una nota. El importe es la diferencia entre lo acreditado después y antes: así
     * varias notas parciales suman exactamente la línea, sin centavos de más ni de menos.
     *
     * @param before       cantidad ya acreditada por notas anteriores
     * @param withoutItbis la nota restituye solo el precio ({@link com.sanigest.billing.policy.TaxRules})
     */
    InvoiceLine credit(BigDecimal before, BigDecimal credited, boolean withoutItbis) {
        var until = InvoiceCalculator.line(before.add(credited), unitPrice, discountPercent, itbisRate);
        var already = InvoiceCalculator.line(before, unitPrice, discountPercent, itbisRate);
        var creditedItbis = until.itbis().subtract(already.itbis());
        var creditedTotal = until.total().subtract(already.total());
        return new InvoiceLine(productId, productName, productType, unit, credited, unitPrice, discountPercent, itbisRate,
            itbisExempt, until.subtotal().subtract(already.subtotal()), until.discount().subtract(already.discount()),
            withoutItbis ? InvoiceCalculator.ZERO : creditedItbis,
            withoutItbis ? creditedTotal.subtract(creditedItbis) : creditedTotal);
    }

    public UUID getProductId() { return productId; }
    public String getProductName() { return productName; }
    public ProductType getProductType() { return productType; }
    public String getUnit() { return unit; }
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
