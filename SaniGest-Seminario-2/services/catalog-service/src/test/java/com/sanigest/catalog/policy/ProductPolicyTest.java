package com.sanigest.catalog.policy;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.dtos.CreateProductCommand;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.ProductCategory;
import com.sanigest.catalog.enums.ProductStatus;
import com.sanigest.catalog.enums.ProductType;
import com.sanigest.catalog.enums.ProductUnit;
import com.sanigest.catalog.enums.StockStatus;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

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
        var command = new CreateProductCommand(10, ProductType.SERVICE, "X", null, ProductCategory.TECHNOLOGY, "746",
            ProductUnit.BOX, null, dec("1.00"), dec("1.00"), dec("18.00"), false, true, null, null, null, null, null,
            ProductStatus.ACTIVE, true, true);
        assertInvalid("barcode: Solo aplica a productos; category: No corresponde al tipo de artículo; "
            + "trackInventory: Solo aplica a productos; unit: No corresponde al tipo de artículo",
            () -> ProductPolicy.check(command));
    }

    @Test
    void inventoryDataRequiresTrackingAndMaxMustNotBeBelowMin() {
        var base = untracked(10, "Caja", null);
        var withData = new CreateProductCommand(10, base.type(), "X", null, base.category(), null, base.unit(), null, base.cost(),
            base.price(), base.taxRate(), false, false, dec("0"), dec("1"), dec("2"), "A1", null, base.status(), true, true);
        assertInvalid("initialStock: Solo aplica si se controlan existencias; location: Solo aplica si se controlan "
            + "existencias; maxStock: Solo aplica si se controlan existencias; minStock: Solo aplica si se controlan "
            + "existencias", () -> ProductPolicy.check(withData));

        assertInvalid("maxStock: Debe ser mayor o igual que el stock mínimo", () -> ProductPolicy.check(limits("5", "4.9")));
        assertDoesNotThrow(() -> ProductPolicy.check(limits("5", "5.00")));
    }

    @Test
    void categoryPriceAndMinimumStockAreRequiredAndCodesHaveAFormat() {
        var command = new CreateProductCommand(10, ProductType.PRODUCT, "X", "SKU 1", null, "746 001", ProductUnit.UNIT,
            null, dec("1.00"), dec("0.00"), dec("18.00"), false, true, null, null, null, null, null, ProductStatus.ACTIVE, true,
            true);
        assertInvalid("barcode: Solo admite letras, números y guiones; category: Es obligatorio; "
            + "minStock: Es obligatorio; price: Debe ser mayor que 0; "
            + "sku: Solo admite letras, números, punto, guion, guion bajo y /", () -> ProductPolicy.check(command));
    }

    @Test
    void typeIsLockedAndTrackingCannotStopWhileThereIsStock() {
        var withStock = Product.create(tracked(10, "Tinta", "A", "3", null), "A", UUID.randomUUID());
        assertInvalid("trackInventory: No se puede desactivar mientras haya existencias",
            () -> ProductPolicy.checkChange(withStock, untracked(10, "Tinta", "A")));
        assertInvalid("trackInventory: No se puede desactivar mientras haya existencias; "
            + "type: No se puede cambiar el tipo de artículo",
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
        return new CreateProductCommand(10, ProductType.PRODUCT, "X", null, ProductCategory.OTHER, null, ProductUnit.UNIT, null,
            dec("1.00"), dec("1.00"), dec("18.00"), false, true, null, dec(min), dec(max), null, null, ProductStatus.ACTIVE,
            true, true);
    }

    @Test
    void onlyAZeroRateItemCanBeExempt() {
        assertInvalid("taxRate: Un artículo exento debe tener tasa 0", () -> ProductPolicy.check(taxed("18.00", true)));
        assertDoesNotThrow(() -> ProductPolicy.check(taxed("0.00", true)));
        // Taxed at 0% (exports): it is not exempt.
        assertDoesNotThrow(() -> ProductPolicy.check(taxed("0.00", false)));
    }

    private static CreateProductCommand taxed(String rate, boolean exempt) {
        return new CreateProductCommand(10, ProductType.SERVICE, "X", null, ProductCategory.CONSULTING, null, ProductUnit.HOUR,
            null, dec("1.00"), dec("1.00"), dec(rate), exempt, false, null, null, null, null, null, ProductStatus.ACTIVE, true,
            true);
    }

    private static void assertInvalid(String message, Executable action) {
        var e = assertThrows(ServiceException.class, action);
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
        assertEquals(message, e.getMessage());
    }
}
