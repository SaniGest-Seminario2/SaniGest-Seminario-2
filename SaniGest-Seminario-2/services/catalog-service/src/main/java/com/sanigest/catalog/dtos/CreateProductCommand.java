package com.sanigest.catalog.dtos;

import com.sanigest.catalog.enums.ProductCategory;
import com.sanigest.catalog.enums.ProductStatus;
import com.sanigest.catalog.enums.ProductType;
import com.sanigest.catalog.enums.ProductUnit;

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
    @Positive(message = "Debe ser un identificador positivo")
    long companyId,

    @NotNull(message = "Es obligatorio")
    ProductType type,

    @NotBlank(message = "Es obligatorio")
    @Size(max = 200, message = "Debe tener como máximo 200 caracteres")
    String name,

    @Size(max = 50, message = "Debe tener como máximo 50 caracteres")
    String sku,

    ProductCategory category,

    @Size(max = 50, message = "Debe tener como máximo 50 caracteres")
    String barcode,

    @NotNull(message = "Es obligatorio")
    ProductUnit unit,

    @Size(max = 1000, message = "Debe tener como máximo 1000 caracteres")
    String description,

    BigDecimal cost,

    BigDecimal price,

    BigDecimal taxRate,

    /** Exempt from ITBIS: it is not the same as taxed at 0% (exports). */
    boolean taxExempt,

    boolean trackInventory,

    BigDecimal initialStock,

    BigDecimal minStock,

    BigDecimal maxStock,

    @Size(max = 150, message = "Debe tener como máximo 150 caracteres")
    String location,

    UUID mainSupplierId,

    @NotNull(message = "Es obligatorio")
    ProductStatus status,

    boolean availableForSale,

    boolean availableForPurchase
) {
    /** No prices or costs: an accidental log must not reveal them. */
    @Override
    public String toString() {
        return "CreateProductCommand[companyId=" + companyId + ", type=" + type + "]";
    }
}
