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
 * Alta de un artículo. Las restricciones de forma se validan con Bean Validation y al interpretar los decimales
 * ({@code ProductGrpcMapper}); las reglas que combinan campos las aplica {@code ProductPolicy}. El actor no forma parte
 * del comando: sale del JWT.
 * <p>
 * Los opcionales llegan ya como {@code null} cuando están vacíos. {@code cost} y {@code price} tienen 2 decimales.
 * {@code sku} {@code null} ⇒ lo genera el servicio.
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

    /** Exento de ITBIS: no es lo mismo que gravado al 0 % (exportaciones). */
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
    /** Sin precios ni costos: un log accidental no debe revelarlos. */
    @Override
    public String toString() {
        return "CreateProductCommand[companyId=" + companyId + ", type=" + type + "]";
    }
}
