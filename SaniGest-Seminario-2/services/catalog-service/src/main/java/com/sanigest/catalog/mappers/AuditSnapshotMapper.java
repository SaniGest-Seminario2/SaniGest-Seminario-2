package com.sanigest.catalog.mappers;

import com.sanigest.catalog.entity.Product;
import com.sanigest.contract.audit.event.DocumentSnapshot;

/**
 * What the audit log compares of a product or service. The codes of the fields are part of what is stored: the screens
 * translate them, so they are not renamed.
 */
public final class AuditSnapshotMapper {

    private AuditSnapshotMapper() {}

    /** Without its stock, which only the documents move. */
    public static DocumentSnapshot of(Product product) {
        return new DocumentSnapshot()
            .with("name", product.getName())
            .with("sku", product.getSku())
            .with("type", product.getType())
            .with("status", product.getStatus())
            .with("category", product.getCategory())
            .with("cost", product.getCost())
            .with("price", product.getPrice())
            .with("taxExempt", product.isTaxExempt())
            .with("taxRate", product.getTaxRate())
            .with("barcode", product.getBarcode())
            .with("unit", product.getUnit())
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
}
