package com.sanigest.catalog.dtos.command;

import com.sanigest.catalog.entity.embeddable.UnitConversion;
import com.sanigest.catalog.enums.status.ProductStatus;
import com.sanigest.catalog.enums.type.ProductTracking;
import com.sanigest.catalog.enums.type.ProductType;
import com.sanigest.catalog.enums.type.ProductUnit;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Creation of an item. The form constraints are validated with Bean Validation and when interpreting the decimals
 * ({@code ProductGrpcMapper}); {@code ProductPolicy} applies the rules that combine fields. The actor is not part of
 * the command: it comes from the JWT.
 * <p>
 * Optional values already arrive as {@code null} when they are empty. {@code cost} and {@code price} have 2 decimals.
 * {@code sku} {@code null} ⇒ the service generates it.
 */
public record CreateProductCommand(
    @Positive(message = "positiveId")
    long companyId,

    @NotNull(message = "required")
    ProductType type,

    @NotBlank(message = "required")
    @Size(max = MAX_NAME, message = "maxCharacters(max=" + MAX_NAME + ")")
    String name,

    @Size(max = MAX_SKU, message = "maxCharacters(max=" + MAX_SKU + ")")
    String sku,

    /** One of the company's: {@code ProductPolicy} requires it. */
    UUID categoryId,
    /** {@code null}: none. */
    UUID brandId,

    @Size(max = MAX_BARCODE, message = "maxCharacters(max=" + MAX_BARCODE + ")")
    String barcode,

    @NotNull(message = "required")
    ProductUnit unit,

    @Size(max = 1000, message = "maxCharacters(max=1000)")
    String description,

    BigDecimal cost,

    BigDecimal price,

    BigDecimal taxRate,

    /** Exempt from ITBIS: it is not the same as taxed at 0% (exports). */
    boolean taxExempt,

    boolean trackInventory,

    /** {@code null}: on creation, {@code NONE}; when editing, the one it has. */
    ProductTracking tracking,

    BigDecimal initialStock,

    BigDecimal minStock,

    BigDecimal maxStock,

    @Size(max = 150, message = "maxCharacters(max=150)")
    String location,

    UUID mainSupplierId,

    @NotNull(message = "required")
    ProductStatus status,

    boolean availableForSale,

    boolean availableForPurchase,

    /** Where {@code initialStock} enters; {@code null}: the default one. Only on creation. */
    UUID warehouseId,

    /** Given to the customer from the date of the invoice; {@code null}: none. Only with {@link ProductTracking#SERIAL}. */
    @Min(value = 1, message = "between(min=1|max=" + MAX_WARRANTY + ")")
    @Max(value = MAX_WARRANTY, message = "between(min=1|max=" + MAX_WARRANTY + ")")
    Integer warrantyMonths,

    /** Besides {@code unit}, in which the stock is counted. */
    List<UnitConversion> units
) {
    public static final int MAX_NAME = 200;
    public static final int MAX_SKU = 50;
    public static final int MAX_WARRANTY = 120;
    public static final int MAX_BARCODE = 50;

    public CreateProductCommand {
        units = List.copyOf(units);
    }

    /** One that is only bought and sold in its own unit. */
    public CreateProductCommand(long companyId, ProductType type, String name, String sku, UUID categoryId, UUID brandId, String barcode,
            ProductUnit unit, String description, BigDecimal cost, BigDecimal price, BigDecimal taxRate, boolean taxExempt,
            boolean trackInventory, ProductTracking tracking, BigDecimal initialStock, BigDecimal minStock, BigDecimal maxStock,
            String location, UUID mainSupplierId, ProductStatus status, boolean availableForSale, boolean availableForPurchase,
            UUID warehouseId, Integer warrantyMonths) {
        this(companyId, type, name, sku, categoryId, brandId, barcode, unit, description, cost, price, taxRate, taxExempt,
            trackInventory, tracking, initialStock, minStock, maxStock, location, mainSupplierId, status, availableForSale,
            availableForPurchase, warehouseId, warrantyMonths, List.of());
    }

    public CreateProductCommand withUnits(List<UnitConversion> others) {
        return new CreateProductCommand(companyId, type, name, sku, categoryId, brandId, barcode, unit, description, cost, price,
            taxRate, taxExempt, trackInventory, tracking, initialStock, minStock, maxStock, location, mainSupplierId, status,
            availableForSale, availableForPurchase, warehouseId, warrantyMonths, others);
    }

    /** The product's own and those of its other units. */
    public List<String> barcodes() {
        return Stream.concat(Stream.of(Optional.ofNullable(barcode)), units.stream().map(other -> Optional.ofNullable(other.barcode())))
            .flatMap(Optional::stream).toList();
    }

    /** No prices or costs: an accidental log must not reveal them. */
    @Override
    public String toString() {
        return "CreateProductCommand[companyId=" + companyId + ", type=" + type + "]";
    }
}
