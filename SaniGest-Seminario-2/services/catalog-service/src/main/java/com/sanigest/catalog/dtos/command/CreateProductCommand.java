package com.sanigest.catalog.dtos.command;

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
import java.util.UUID;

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

    @Size(max = 50, message = "maxCharacters(max=50)")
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
    Integer warrantyMonths
) {
    public static final int MAX_NAME = 200;
    public static final int MAX_SKU = 50;
    public static final int MAX_WARRANTY = 120;

    /** No prices or costs: an accidental log must not reveal them. */
    @Override
    public String toString() {
        return "CreateProductCommand[companyId=" + companyId + ", type=" + type + "]";
    }
}
