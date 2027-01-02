package com.sanigest.catalog.support;

import com.sanigest.catalog.dtos.command.CreateProductCommand;
import com.sanigest.catalog.entity.embeddable.UnitConversion;
import com.sanigest.catalog.enums.category.SystemCategory;
import com.sanigest.catalog.enums.status.ProductStatus;
import com.sanigest.catalog.enums.type.ProductTracking;
import com.sanigest.catalog.enums.type.ProductType;
import com.sanigest.catalog.enums.type.ProductUnit;

import java.math.BigDecimal;
import java.util.UUID;

/** Valid commands for the tests; each {@code with} returns a modified copy. */
public final class ProductCommands {

    private ProductCommands() {}

    public static BigDecimal dec(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    /** Product with inventory tracking. */
    public static CreateProductCommand tracked(long companyId, String name, String sku, String stock, String min) {
        return new CreateProductCommand(companyId, ProductType.PRODUCT, name, sku, SystemCategory.TECHNOLOGY.idFor(companyId), null, null,
            ProductUnit.UNIT, "Descripción", dec("850.00"), dec("1250.00"), dec("18.00"), false, true, null, dec(stock), dec(min),
            null, "Pasillo 1", null, ProductStatus.ACTIVE, true, true, null, null);
    }

    public static CreateProductCommand untracked(long companyId, String name, String sku) {
        return new CreateProductCommand(companyId, ProductType.PRODUCT, name, sku, SystemCategory.OTHER.idFor(companyId), null, null, ProductUnit.BOX, null,
            dec("10.00"), dec("20.00"), dec("0.00"), true, false, null, null, null, null, null, null, ProductStatus.ACTIVE, true,
            false, null, null);
    }

    public static CreateProductCommand service(long companyId, String name, String sku) {
        return new CreateProductCommand(companyId, ProductType.SERVICE, name, sku, SystemCategory.CONSULTING.idFor(companyId), null, null,
            ProductUnit.HOUR, null, dec("8000.00"), dec("18500.00"), dec("18.00"), false, false, null, null, null, null, null, null,
            ProductStatus.ACTIVE, true, false, null, null);
    }

    public static CreateProductCommand withCost(CreateProductCommand command, String cost) {
        return new CreateProductCommand(command.companyId(), command.type(), command.name(), command.sku(),
            command.categoryId(), command.brandId(), command.barcode(), command.unit(),
            command.description(), dec(cost), command.price(), command.taxRate(), command.taxExempt(),
            command.trackInventory(), command.tracking(), command.initialStock(),
            command.minStock(), command.maxStock(), command.location(), command.mainSupplierId(), command.status(),
            command.availableForSale(),
            command.availableForPurchase(), command.warehouseId(), command.warrantyMonths());
    }

    public static CreateProductCommand withTracking(CreateProductCommand command, ProductTracking tracking) {
        return new CreateProductCommand(command.companyId(), command.type(), command.name(), command.sku(),
            command.categoryId(), command.brandId(), command.barcode(), command.unit(),
            command.description(), command.cost(), command.price(), command.taxRate(), command.taxExempt(),
            command.trackInventory(), tracking, command.initialStock(), command.minStock(),
            command.maxStock(), command.location(), command.mainSupplierId(), command.status(),
            command.availableForSale(), command.availableForPurchase(), command.warehouseId(),
            command.warrantyMonths());
    }

    public static CreateProductCommand withBarcode(CreateProductCommand command, String barcode) {
        return new CreateProductCommand(command.companyId(), command.type(), command.name(), command.sku(),
            command.categoryId(), command.brandId(), barcode, command.unit(),
            command.description(), command.cost(), command.price(), command.taxRate(), command.taxExempt(),
            command.trackInventory(), command.tracking(), command.initialStock(), command.minStock(),
            command.maxStock(), command.location(), command.mainSupplierId(), command.status(),
            command.availableForSale(), command.availableForPurchase(), command.warehouseId(),
            command.warrantyMonths(), command.units());
    }

    /** Bought and sold in {@code unit} too, which holds {@code factor} of its own. */
    public static UnitConversion holding(long companyId, ProductUnit unit, String factor, String barcode) {
        return new UnitConversion(companyId, unit, dec(factor), barcode, true, true);
    }

    public static CreateProductCommand withSupplier(CreateProductCommand command, UUID supplierId) {
        return new CreateProductCommand(command.companyId(), command.type(), command.name(), command.sku(),
            command.categoryId(), command.brandId(), command.barcode(), command.unit(),
            command.description(), command.cost(), command.price(), command.taxRate(), command.taxExempt(),
            command.trackInventory(), command.tracking(), command.initialStock(), command.minStock(),
            command.maxStock(), command.location(), supplierId, command.status(), command.availableForSale(),
            command.availableForPurchase(), command.warehouseId(), command.warrantyMonths());
    }

    public static CreateProductCommand inWarehouse(CreateProductCommand command, UUID warehouseId) {
        return new CreateProductCommand(command.companyId(), command.type(), command.name(), command.sku(),
            command.categoryId(), command.brandId(), command.barcode(), command.unit(),
            command.description(), command.cost(), command.price(), command.taxRate(), command.taxExempt(),
            command.trackInventory(), command.tracking(), command.initialStock(), command.minStock(),
            command.maxStock(), command.location(), command.mainSupplierId(), command.status(),
            command.availableForSale(), command.availableForPurchase(), warehouseId, command.warrantyMonths());
    }

    public static CreateProductCommand serialized(long companyId, String name, String sku, Integer warrantyMonths) {
        var command = withTracking(tracked(companyId, name, sku, null, "1"), ProductTracking.SERIAL);
        return new CreateProductCommand(command.companyId(), command.type(), command.name(), command.sku(),
            command.categoryId(), command.brandId(), command.barcode(), command.unit(),
            command.description(), command.cost(), command.price(), command.taxRate(), command.taxExempt(),
            command.trackInventory(), command.tracking(), command.initialStock(), command.minStock(),
            command.maxStock(), command.location(), command.mainSupplierId(), command.status(),
            command.availableForSale(), command.availableForPurchase(), command.warehouseId(),
            warrantyMonths);
    }

    /** With another category and brand. */
    public static CreateProductCommand classified(CreateProductCommand command, UUID categoryId, UUID brandId) {
        return new CreateProductCommand(command.companyId(), command.type(), command.name(), command.sku(),
            categoryId, brandId, command.barcode(), command.unit(),
            command.description(), command.cost(), command.price(), command.taxRate(), command.taxExempt(),
            command.trackInventory(), command.tracking(), command.initialStock(), command.minStock(),
            command.maxStock(), command.location(), command.mainSupplierId(), command.status(),
            command.availableForSale(), command.availableForPurchase(), command.warehouseId(), command.warrantyMonths());
    }
}
