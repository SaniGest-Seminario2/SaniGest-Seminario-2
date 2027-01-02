package com.sanigest.catalog.mappers;

import static com.sanigest.catalog.mappers.ContractValues.formatQuantity;

import com.sanigest.catalog.dtos.view.ProductBrand;
import com.sanigest.catalog.dtos.view.ProductCategory;
import com.sanigest.catalog.entity.Product;
import com.sanigest.contract.audit.event.DocumentSnapshot;

import java.util.stream.Collectors;

/**
 * What the audit log compares of a product or service. The codes of the fields are part of what is stored: the screens
 * translate them, so they are not renamed.
 */
public final class AuditSnapshotMapper {

    private AuditSnapshotMapper() {}

    /**
     * Without its stock, which only the documents move.
     *
     * @param category {@code null} without one. By its name, which is what whoever reads the log recognizes, or by its system code
     * @param brand    {@code null} without one
     */
    public static DocumentSnapshot of(Product product, ProductCategory category, ProductBrand brand) {
        return new DocumentSnapshot()
            .with("name", product.getName())
            .with("sku", product.getSku())
            .with("type", product.getType())
            .with("attributes", describe(product))
            .with("status", product.getStatus())
            .with("category", category == null ? null : category.nameOrCode())
            .with("brand", brand == null ? null : brand.name())
            .with("cost", product.getCost())
            .with("price", product.getPrice())
            .with("taxExempt", product.isTaxExempt())
            .with("taxRate", product.getTaxRate())
            .with("barcode", product.getBarcode())
            .with("unit", product.getUnit())
            .with("units", describeUnits(product))
            .with("description", product.getDescription())
            .with("trackInventory", product.isTrackInventory())
            .with("tracking", product.getTracking())
            .with("warrantyMonths", product.getWarrantyMonths())
            .with("minStock", product.getMinStock())
            .with("maxStock", product.getMaxStock())
            .with("location", product.getLocation())
            .with("mainSupplierId", product.getMainSupplierId())
            .with("availableForSale", product.isAvailableForSale())
            .with("availableForPurchase", product.isAvailableForPurchase());
    }

    /** {@code BOX: 12 (746001); PACKAGE: 6}. {@code null} without other units. */
    private static String describeUnits(Product product) {
        return product.getUnits().isEmpty() ? null : product.getUnits().stream()
            .map(other -> other.unit() + ": " + formatQuantity(other.factor()) + (other.barcode() == null ? "" : " (" + other.barcode() + ")"))
            .collect(Collectors.joining("; "));
    }

    /** {@code Talla: S, M; Color: Rojo}. {@code null} if it is neither a parent nor a variant. */
    private static String describe(Product product) {
        return product.getAttributes().isEmpty() ? null : product.getAttributes().stream()
            .map(attribute -> attribute.name() + ": " + String.join(", ", attribute.values())).collect(Collectors.joining("; "));
    }
}
