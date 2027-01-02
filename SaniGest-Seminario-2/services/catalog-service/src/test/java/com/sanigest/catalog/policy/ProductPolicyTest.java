package com.sanigest.catalog.policy;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.dtos.command.CreateProductCommand;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.category.SystemCategory;
import com.sanigest.catalog.enums.status.ProductStatus;
import com.sanigest.catalog.enums.status.StockStatus;
import com.sanigest.catalog.enums.type.ProductTracking;
import com.sanigest.catalog.enums.type.ProductType;
import com.sanigest.catalog.enums.type.ProductUnit;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class ProductPolicyTest {

    @Test
    void validCommandsPass() {
        assertDoesNotThrow(() -> ProductPolicy.check(tracked(10, "Tinta", null, "3", "5")));
        assertDoesNotThrow(() -> ProductPolicy.check(untracked(10, "Caja", null)));
        assertDoesNotThrow(() -> ProductPolicy.check(service(10, "Consultoría", null)));
    }

    @Test
    void serviceRejectsEverythingThatOnlyAppliesToProducts() {
        var command = new CreateProductCommand(10, ProductType.SERVICE, "X", null, SystemCategory.TECHNOLOGY.idFor(10), null, "746",
            ProductUnit.BOX, null, dec("1.00"), dec("1.00"), dec("18.00"), false, true, null, null, null, null, null, null,
            ProductStatus.ACTIVE, true, true, null, null);
        assertInvalid("barcode: onlyProducts; trackInventory: onlyProducts; unit: categoryTypeMismatch",
            () -> ProductPolicy.check(command));
    }

    @Test
    void inventoryDataRequiresTrackingAndMaxMustNotBeBelowMin() {
        var base = untracked(10, "Caja", null);
        var withData = new CreateProductCommand(10, base.type(), "X", null, base.categoryId(), null, null, base.unit(), null, base.cost(),
            base.price(), base.taxRate(), false, false, null, dec("0"), dec("1"), dec("2"), "A1", null, base.status(), true, true, null, null);
        assertInvalid("initialStock: onlyTracked; location: onlyTracked; maxStock: onlyTracked; minStock: onlyTracked", () -> ProductPolicy.check(withData));

        assertInvalid("maxStock: maxBelowMin", () -> ProductPolicy.check(limits("5", "4.9")));
        assertDoesNotThrow(() -> ProductPolicy.check(limits("5", "5.00")));
    }

    @Test
    void categoryPriceAndMinimumStockAreRequiredAndCodesHaveAFormat() {
        var command = new CreateProductCommand(10, ProductType.PRODUCT, "X", "SKU 1", null, null, "746 001", ProductUnit.UNIT,
            null, dec("1.00"), dec("0.00"), dec("18.00"), false, true, null, null, null, null, null, null, ProductStatus.ACTIVE, true,
            true, null, null);
        assertInvalid("barcode: invalidBarcode; categoryId: required; minStock: required; price: greaterThan(min=0); sku: invalidSku", () -> ProductPolicy.check(command));
    }

    @Test
    void otherUnitsAreDifferentAndHoldSomething() {
        var water = withBarcode(tracked(10, "Agua", null, null, "1"), "7460");
        assertDoesNotThrow(() -> ProductPolicy.check(water.withUnits(List.of(holding(10, ProductUnit.BOX, "24", "7460-C"),
            holding(10, ProductUnit.PACKAGE, "0.5", null)))));
        assertInvalid("units[0].unit: unitRepeated; units[1].factor: greaterThan(min=0); units[2].barcode: barcodeRepeated; "
            + "units[2].unit: unitRepeated; units[3].barcode: invalidBarcode; units[3].unit: categoryTypeMismatch",
            () -> ProductPolicy.check(water.withUnits(List.of(holding(10, ProductUnit.UNIT, "24", null),
                holding(10, ProductUnit.BOX, "0", "7461a"), holding(10, ProductUnit.BOX, "12", "7461A"),
                holding(10, ProductUnit.HOUR, "1", "74 60")))));
        assertInvalid("units: onlyProducts", () -> ProductPolicy.check(service(10, "Consultoría", null).withUnits(List.of(
            holding(10, ProductUnit.BOX, "12", null)))));
    }

    @Test
    void typeIsLockedAndTrackingCannotStopWhileThereIsStock() {
        var withStock = Product.create(tracked(10, "Tinta", "A", "3", null), "A", UUID.randomUUID());
        assertInvalid("trackInventory: itemHasStock",
            () -> ProductPolicy.checkChange(withStock, untracked(10, "Tinta", "A")));
        assertInvalid("trackInventory: itemHasStock; type: itemTypeLocked",
            () -> ProductPolicy.checkChange(withStock, service(10, "Tinta", "A")));

        var empty = Product.create(tracked(10, "Tinta", "A", "0.0000", null), "A", UUID.randomUUID());
        assertDoesNotThrow(() -> ProductPolicy.checkChange(empty, untracked(10, "Tinta", "A")));
    }

    @Test
    void stockStatusComparesWithTheMinimumOrZero() {
        assertEquals(StockStatus.OUT_OF_STOCK, StockStatus.of(dec("0.0000"), dec("5")));
        assertEquals(StockStatus.OUT_OF_STOCK, StockStatus.of(dec("0"), null));
        assertEquals(StockStatus.OUT_OF_STOCK, StockStatus.of(dec("-3"), dec("5")));
        assertEquals(StockStatus.LOW, StockStatus.of(dec("4.9999"), dec("5")));
        assertEquals(StockStatus.AT_MINIMUM, StockStatus.of(dec("5.0000"), dec("5")));
        assertEquals(StockStatus.AVAILABLE, StockStatus.of(dec("5.1"), dec("5")));
        assertEquals(StockStatus.AVAILABLE, StockStatus.of(dec("1"), null));
    }

    private static CreateProductCommand limits(String min, String max) {
        return new CreateProductCommand(10, ProductType.PRODUCT, "X", null, SystemCategory.OTHER.idFor(10), null, null, ProductUnit.UNIT, null,
            dec("1.00"), dec("1.00"), dec("18.00"), false, true, null, null, dec(min), dec(max), null, null, ProductStatus.ACTIVE,
            true, true, null, null);
    }

    @Test
    void onlyAZeroRateItemCanBeExempt() {
        assertInvalid("taxRate: exemptItemRate", () -> ProductPolicy.check(taxed("18.00", true)));
        assertDoesNotThrow(() -> ProductPolicy.check(taxed("0.00", true)));
        // Taxed at 0% (exports): it is not exempt.
        assertDoesNotThrow(() -> ProductPolicy.check(taxed("0.00", false)));
    }

    @Test
    void onlyAProductWithSerialsHasAWarrantyAndItsUnitsEnterWithTheirs() {
        assertDoesNotThrow(() -> ProductPolicy.check(serialized(10, "Laptop", null, 12)));
        assertInvalid("warrantyMonths: onlySerialized",
            () -> ProductPolicy.check(withTracking(serialized(10, "Laptop", null, 12), ProductTracking.LOT)));
        assertInvalid("initialStock: serialInitialStock",
            () -> ProductPolicy.check(withTracking(tracked(10, "Laptop", null, "3", "1"), ProductTracking.SERIAL)));
    }

    private static CreateProductCommand taxed(String rate, boolean exempt) {
        return new CreateProductCommand(10, ProductType.SERVICE, "X", null, SystemCategory.CONSULTING.idFor(10), null, null, ProductUnit.HOUR,
            null, dec("1.00"), dec("1.00"), dec(rate), exempt, false, null, null, null, null, null, null, ProductStatus.ACTIVE, true,
            true, null, null);
    }

    private static void assertInvalid(String message, Executable action) {
        var exception = assertThrows(ServiceException.class, action);
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertEquals(message, exception.getMessage());
    }
}
