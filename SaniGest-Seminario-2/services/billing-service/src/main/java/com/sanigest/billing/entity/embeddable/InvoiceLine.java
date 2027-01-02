package com.sanigest.billing.entity.embeddable;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.dtos.integration.SalePrice;
import com.sanigest.billing.enums.type.ProductType;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;
import com.sanigest.validation.format.UnitQuantity;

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
 * Line of an invoice, quote or recurring invoice: a catalog product or service. {@code productName} and
 * {@code productType} are the catalog's when saving: they do not change if they are later edited there. {@code itbisExempt} distinguishes "exempt" from
 * "taxed at rate 0" (same amount; it matters in the 606/607 tax reports). The service calculates the amounts.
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

    /** The one of {@code quantity} and {@code unitPrice}; {@code null} in lines from before it was stored: the product's own. */
    @Column(length = 20)
    private String unit;

    /** How many of the product's own unit {@code unit} held in the catalog when saving. */
    @Column(name = "unit_factor", nullable = false, precision = 16, scale = 6)
    private BigDecimal unitFactor;

    /** The catalog's category when saving; {@code null} without one and in lines from before it was stored. */
    @Column(name = "category_id")
    private UUID categoryId;

    /** The item it was a variant of when saving; {@code null} if it was not one and in lines from before it was stored. */
    @Column(name = "parent_id")
    private UUID parentId;

    @Column(name = "parent_name", length = 200)
    private String parentName;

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

    /** The customer's price list that gave the unit price; {@code null}: the item's own price, or a line from before it was stored. */
    @Column(name = "price_list_id")
    private UUID priceListId;

    @Column(name = "price_list_name", length = 100)
    private String priceListName;

    /** The unit price was set by hand, and this is the one it would have had; {@code null} if nobody changed it. */
    @Column(name = "original_price", precision = 18, scale = 2)
    private BigDecimal originalPrice;

    @Column(length = 60)
    private String lot;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false)
    private String[] serials = {};

    protected InvoiceLine() {}

    InvoiceLine(UUID productId, String productName, ProductType productType, String unit, BigDecimal unitFactor, UUID categoryId,
            UUID parentId, String parentName, BigDecimal quantity, BigDecimal unitPrice, BigDecimal discountPercent, BigDecimal itbisRate, boolean itbisExempt,
            BigDecimal subtotal, BigDecimal discount, BigDecimal itbis, BigDecimal total, UUID priceListId, String priceListName,
            BigDecimal originalPrice, String lot, List<String> serials) {
        this.productId = productId;
        this.productName = productName;
        this.productType = productType;
        this.unit = unit;
        this.unitFactor = unitFactor;
        this.categoryId = categoryId;
        this.parentId = parentId;
        this.parentName = parentName;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
        this.discountPercent = discountPercent;
        this.itbisRate = itbisRate;
        this.itbisExempt = itbisExempt;
        this.subtotal = subtotal;
        this.discount = discount;
        this.itbis = itbis;
        this.total = total;
        this.priceListId = priceListId;
        this.priceListName = priceListName;
        this.originalPrice = originalPrice;
        this.lot = lot;
        this.serials = serials.toArray(String[]::new);
    }

    /** Already validated line of an invoice or quote, with the item's data that are stored. */
    public static InvoiceLine of(InvoiceLineCommand line, CatalogItem item) {
        Objects.requireNonNull(item, "product");
        var amounts = InvoiceCalculator.calculateLine(line.quantity(), line.unitPrice(), line.discountPercent(),
            line.itbisRate());
        return new InvoiceLine(line.productId(), item.name(), item.type(), line.unit() == null ? item.unit() : line.unit(), line.unitFactor(), item.categoryId(),
            item.parentId(), item.parentName(), line.quantity(),
            InvoiceCalculator.roundToCents(line.unitPrice()), InvoiceCalculator.roundToCents(line.discountPercent()),
            InvoiceCalculator.roundToCents(line.itbisRate()), line.itbisExempt(), amounts.subtotal(),
            amounts.discount(),
            amounts.itbis(), amounts.total(), line.priceListId(), line.priceListName(),
            line.originalPrice() == null ? null : InvoiceCalculator.roundToCents(line.originalPrice()), line.lot(), line.serials());
    }

    /**
     * Price each product had from the lists or the catalog when saved, for its own unit, also if another one was set by hand. It is the same
     * on all its lines.
     */
    public static Map<UUID, SalePrice> prices(List<InvoiceLine> lines) {
        return lines.stream().collect(Collectors.toMap(invoiceLine -> invoiceLine.productId,
            invoiceLine -> (invoiceLine.originalPrice != null ? SalePrice.own(invoiceLine.originalPrice)
                : new SalePrice(invoiceLine.unitPrice, invoiceLine.priceListId, invoiceLine.priceListName))
                .ofOwnUnit(invoiceLine.unitFactor), (first, same) -> first));
    }

    /**
     * Somebody already set this price by hand for the product.
     *
     * @param chosen unit of the price; {@code null}: the product's own
     */
    public boolean hasManualPrice(UUID product, String chosen, BigDecimal price) {
        boolean sameUnit = chosen == null ? unitFactor.compareTo(BigDecimal.ONE) == 0 : chosen.equals(unit);
        return originalPrice != null && productId.equals(product) && sameUnit && unitPrice.compareTo(price) == 0;
    }

    /** What it moves of the stock. */
    public BigDecimal ownUnitQuantity() {
        return UnitQuantity.toOwnUnit(quantity, unitFactor);
    }

    public static InvoiceCalculator.Amounts sum(List<InvoiceLine> lines) {
        return InvoiceCalculator.sum(lines.stream()
            .map(invoiceLine -> new InvoiceCalculator.Amounts(invoiceLine.subtotal, invoiceLine.discount,
                invoiceLine.itbis, invoiceLine.total)).toList());
    }

    /**
     * The part of this line that a note credits. The amount is the difference between what was credited after and
     * before: that way several partial notes add up exactly to the line, without a cent too many or too few.
     *
     * @param before       quantity already credited by earlier notes
     * @param chosen       serial numbers it brings back
     * @param withoutItbis the note only returns the price ({@link com.sanigest.billing.policy.TaxRules})
     */
    InvoiceLine credit(BigDecimal before, BigDecimal credited, List<String> chosen, boolean withoutItbis) {
        var until = InvoiceCalculator.calculateLine(before.add(credited), unitPrice, discountPercent, itbisRate);
        var already = InvoiceCalculator.calculateLine(before, unitPrice, discountPercent, itbisRate);
        var creditedItbis = until.itbis().subtract(already.itbis());
        var creditedTotal = until.total().subtract(already.total());
        return new InvoiceLine(productId, productName, productType, unit, unitFactor, categoryId, parentId, parentName, credited, unitPrice,
            discountPercent, itbisRate, itbisExempt, until.subtotal().subtract(already.subtotal()), until.discount().subtract(already.discount()),
            withoutItbis ? InvoiceCalculator.ZERO : creditedItbis,
            withoutItbis ? creditedTotal.subtract(creditedItbis) : creditedTotal, priceListId, priceListName, null, lot, chosen);
    }

    public UUID getProductId() { return productId; }
    public String getProductName() { return productName; }
    public ProductType getProductType() { return productType; }
    public String getUnit() { return unit; }
    public BigDecimal getUnitFactor() { return unitFactor; }
    public UUID getCategoryId() { return categoryId; }
    public UUID getParentId() { return parentId; }
    public String getParentName() { return parentName; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public BigDecimal getDiscountPercent() { return discountPercent; }
    public BigDecimal getItbisRate() { return itbisRate; }
    public boolean isItbisExempt() { return itbisExempt; }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getDiscount() { return discount; }
    public BigDecimal getItbis() { return itbis; }
    public BigDecimal getTotal() { return total; }
    public UUID getPriceListId() { return priceListId; }
    public String getPriceListName() { return priceListName; }
    public BigDecimal getOriginalPrice() { return originalPrice; }
    /** The one chosen when invoicing; {@code null}: what expired first. */
    public String getLot() { return lot; }
    /** One for each unit; empty without them. */
    public List<String> getSerials() { return List.of(serials); }
}
