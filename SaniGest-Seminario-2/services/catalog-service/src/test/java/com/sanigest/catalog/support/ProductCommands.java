package com.sanigest.catalog.support;

import com.sanigest.catalog.dtos.CreateProductCommand;
import com.sanigest.catalog.enums.ProductCategory;
import com.sanigest.catalog.enums.ProductStatus;
import com.sanigest.catalog.enums.ProductType;
import com.sanigest.catalog.enums.ProductUnit;

import java.math.BigDecimal;
import java.util.UUID;

/** Comandos válidos para las pruebas; cada {@code with} devuelve una copia modificada. */
public final class ProductCommands {

    private ProductCommands() {}

    public static BigDecimal dec(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    /** Producto con control de inventario. */
    public static CreateProductCommand tracked(long companyId, String name, String sku, String stock, String min) {
        return new CreateProductCommand(companyId, ProductType.PRODUCT, name, sku, ProductCategory.TECHNOLOGY, "746001",
            ProductUnit.UNIT, "Descripción", dec("850.00"), dec("1250.00"), dec("18.00"), false, true, dec(stock), dec(min),
            null, "Pasillo 1", null, ProductStatus.ACTIVE, true, true);
    }

    public static CreateProductCommand untracked(long companyId, String name, String sku) {
        return new CreateProductCommand(companyId, ProductType.PRODUCT, name, sku, ProductCategory.OTHER, null, ProductUnit.BOX, null,
            dec("10.00"), dec("20.00"), dec("0.00"), true, false, null, null, null, null, null, ProductStatus.ACTIVE, true,
            false);
    }

    public static CreateProductCommand service(long companyId, String name, String sku) {
        return new CreateProductCommand(companyId, ProductType.SERVICE, name, sku, ProductCategory.CONSULTING, null,
            ProductUnit.HOUR, null, dec("8000.00"), dec("18500.00"), dec("18.00"), false, false, null, null, null, null, null,
            ProductStatus.ACTIVE, true, false);
    }

    public static CreateProductCommand withCost(CreateProductCommand c, String cost) {
        return new CreateProductCommand(c.companyId(), c.type(), c.name(), c.sku(), c.category(), c.barcode(), c.unit(),
            c.description(), dec(cost), c.price(), c.taxRate(), c.taxExempt(), c.trackInventory(), c.initialStock(),
            c.minStock(), c.maxStock(), c.location(), c.mainSupplierId(), c.status(), c.availableForSale(),
            c.availableForPurchase());
    }

    public static CreateProductCommand withSupplier(CreateProductCommand c, UUID supplierId) {
        return new CreateProductCommand(c.companyId(), c.type(), c.name(), c.sku(), c.category(), c.barcode(), c.unit(),
            c.description(), c.cost(), c.price(), c.taxRate(), c.taxExempt(), c.trackInventory(), c.initialStock(), c.minStock(),
            c.maxStock(), c.location(), supplierId, c.status(), c.availableForSale(), c.availableForPurchase());
    }
}
