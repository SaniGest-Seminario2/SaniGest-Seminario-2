package com.sanigest.catalog.service;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.dtos.command.CreateProductCommand;
import com.sanigest.catalog.dtos.command.CreateVariantsCommand;
import com.sanigest.catalog.dtos.command.NewVariant;
import com.sanigest.catalog.dtos.command.UpdateProductCommand;
import com.sanigest.catalog.dtos.query.ProductQuery;
import com.sanigest.catalog.dtos.summary.ProductSummary;
import com.sanigest.catalog.dtos.view.ProductAttribute;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.filter.VariantFilter;
import com.sanigest.catalog.enums.sort.ProductSort;
import com.sanigest.catalog.enums.status.ProductStatus;
import com.sanigest.catalog.enums.status.StockStatus;
import com.sanigest.catalog.enums.type.ProductTracking;
import com.sanigest.catalog.enums.type.ProductUnit;
import com.sanigest.catalog.inventory.dtos.command.AdjustStockCommand;
import com.sanigest.catalog.inventory.enums.category.StockAdjustmentReason;
import com.sanigest.catalog.inventory.service.StockAdjustmentService;
import com.sanigest.catalog.support.StockChecks;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Real persistence in PostgreSQL with the schema of the Flyway migrations. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class VariantServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final List<ProductAttribute> ATTRIBUTES = List.of(new ProductAttribute("Talla", List.of("S", "M", "L")),
        new ProductAttribute("Color", List.of("Rojo", "Azul")));

    @Autowired private VariantService variants;
    @Autowired private ProductService products;
    @Autowired private StockAdjustmentService adjustments;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("TRUNCATE warehouses, stock_levels, stock_reservations, stock_adjustments, stock_adjustment_lines,"
            + " products, product_sku_counters, stock_movements, outbox_events CASCADE");
    }

    @AfterEach
    void theStockAddsUp() {
        StockChecks.assertTotalsMatchLevels(jdbc);
        StockChecks.assertHistoryAddsUp(jdbc);
    }

    private Product shirt(long companyId) {
        return products.create(tracked(companyId, "Camiseta", "CAM", null, "1"), ACTOR);
    }

    private static NewVariant variant(String size, String color) {
        return new NewVariant(List.of(size, color), null, null, null, null, dec("5"));
    }

    private static NewVariant withSku(String sku, String size, String color) {
        return new NewVariant(List.of(size, color), sku, null, null, null, null);
    }

    private static List<NewVariant> everyCombination() {
        var all = new ArrayList<NewVariant>();
        for (String size : ATTRIBUTES.get(0).values()) {
            for (String color : ATTRIBUTES.get(1).values()) all.add(variant(size, color));
        }
        return all;
    }

    private static CreateVariantsCommand command(Product parent, List<ProductAttribute> attributes, List<NewVariant> variants) {
        return new CreateVariantsCommand(parent.getCompanyId(), parent.getId(), parent.getVersion(), attributes, variants, true,
            ProductTracking.NONE, dec("2"));
    }

    private Product withEveryVariant() {
        return variants.create(command(shirt(10), ATTRIBUTES, everyCombination()), ACTOR);
    }

    private List<Product> variantsOf(Product parent) {
        return list("", "", null, parent.getId(), VariantFilter.ALL);
    }

    private List<Product> list(String text, String code, StockStatus stock, UUID parentId, VariantFilter filter) {
        return products.list(new ProductQuery(10, 0, 100, text, code, null, stock, null, ProductSort.NAME_ASC, false, parentId, filter),
            (product, count) -> product).items();
    }

    private static List<String> names(List<Product> products) {
        return products.stream().map(Product::getName).toList();
    }

    private static void assertRejected(String message, Executable call) {
        var exception = assertThrows(ServiceException.class, call);
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertEquals(message, exception.getMessage());
    }

    @Test
    void threeSizesAndTwoColorsAreSixProductsWithTheirOwnStock() {
        var parent = products.get(10, withEveryVariant().getId());
        assertTrue(parent.hasVariants());
        assertEquals(ATTRIBUTES, parent.getAttributes());
        assertFalse(parent.isTrackInventory() || parent.isAvailableForSale() || parent.isAvailableForPurchase());
        assertNull(parent.getCurrentStock());
        assertNull(products.findParentName(parent));

        var created = variantsOf(parent);
        assertEquals(List.of("Camiseta - L / Azul", "Camiseta - L / Rojo", "Camiseta - M / Azul", "Camiseta - M / Rojo",
            "Camiseta - S / Azul", "Camiseta - S / Rojo"), names(created));
        assertEquals(List.of("CAM-01", "CAM-02", "CAM-03", "CAM-04", "CAM-05", "CAM-06"),
            created.stream().map(Product::getSku).sorted().toList());
        for (var variant : created) {
            assertFalse(variant.hasVariants());
            assertEquals("Camiseta", products.findParentName(variant));
            assertTrue(variant.isAvailableForSale());
            assertEquals(dec("1250.00"), variant.getPrice());
            assertEquals(parent.getCategoryId(), variant.getCategoryId());
        }

        var counted = created.getFirst();
        adjustments.adjust(new AdjustStockCommand(10, null, UUID.randomUUID(), StockAdjustmentReason.COUNT, null,
            List.of(new AdjustStockCommand.Line(counted.getId(), dec("5"), dec("4")))), ACTOR);
        for (var variant : variantsOf(parent)) {
            assertEquals(0, variant.getCurrentStock().compareTo(dec(variant.getId().equals(counted.getId()) ? "4" : "5")), variant.getSku());
        }
    }

    @Test
    void aVariantCanHaveItsOwnCodesAndPrices() {
        var parent = variants.create(command(shirt(10), ATTRIBUTES, List.of(
            new NewVariant(List.of("S", "Rojo"), "ROJA-S", "7460001", dec("900.00"), dec("1500.00"), null), variant("M", "Rojo"))), ACTOR);
        var red = list("", "ROJA-S", null, null, VariantFilter.ALL).getFirst();
        assertEquals("7460001", red.getBarcode());
        assertEquals(dec("900.00"), red.getCost());
        assertEquals(dec("1500.00"), red.getPrice());
        assertEquals(0, red.getCurrentStock().signum());
        assertEquals(List.of("CAM-01", "ROJA-S"), variantsOf(parent).stream().map(Product::getSku).sorted().toList());
    }

    /** A box of each color has its own barcode. */
    @Test
    void variantsTakeTheUnitsOfTheParentWithoutTheirBarcode() {
        var shirt = products.create(untracked(10, "Camiseta", "CAM").withUnits(List.of(holding(10, ProductUnit.UNIT, "12", "746"))), ACTOR);
        var parent = variants.create(command(shirt, ATTRIBUTES, List.of(variant("S", "Rojo"))), ACTOR);
        assertEquals(List.of(holding(10, ProductUnit.UNIT, "12", null)), variantsOf(parent).getFirst().getUnits());
    }

    /** All or nothing, and the parent stays as it was. */
    @Test
    void aRepeatedSkuCreatesNothing() {
        products.create(service(10, "Estampado", "EST"), ACTOR);
        var shirt = shirt(10);
        assertRejected("variants[1].sku: skuTaken; variants[3].sku: skuTaken", () -> variants.create(command(shirt, ATTRIBUTES,
            List.of(variant("S", "Rojo"), withSku("est", "M", "Rojo"), withSku("NEW", "L", "Rojo"), withSku("new", "L", "Azul"))), ACTOR));
        assertFalse(products.get(10, shirt.getId()).hasVariants());
        assertEquals(List.of(), variantsOf(shirt));
    }

    @Test
    void moreVariantsAreAddedLaterButNeverTheSameOne() {
        var parent = variants.create(command(shirt(10), ATTRIBUTES, List.of(variant("S", "Rojo"))), ACTOR);
        assertRejected("variants[0].values: variantExists",
            () -> variants.create(command(parent, ATTRIBUTES, List.of(variant("S", "Rojo"))), ACTOR));
        var larger = List.of(new ProductAttribute("Talla", List.of("S", "M", "L", "XL")), ATTRIBUTES.get(1));
        var updated = variants.create(command(parent, larger, List.of(variant("XL", "Azul"))), ACTOR);
        assertEquals(larger, updated.getAttributes());
        assertEquals(List.of("Camiseta - S / Rojo", "Camiseta - XL / Azul"), names(variantsOf(updated)));

        var stale = assertThrows(ServiceException.class,
            () -> variants.create(command(parent, larger, List.of(variant("M", "Azul"))), ACTOR));
        assertNotEquals(ErrorCode.INVALID_ARGUMENT, stale.getCode());
        // The database does not accept it either.
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("UPDATE products SET attributes ="
            + " (SELECT attributes FROM products WHERE sku = 'CAM-01') WHERE sku = 'CAM-02'"));
    }

    @Test
    void anItemWithHistoryCannotBecomeTheParent() {
        var shirt = products.create(tracked(10, "Camiseta", "CAM", "3", "1"), ACTOR);
        assertRejected("productId: variantParentInUse", () -> variants.create(command(shirt, ATTRIBUTES, everyCombination()), ACTOR));
        adjustments.adjust(new AdjustStockCommand(10, null, UUID.randomUUID(), StockAdjustmentReason.COUNT, null,
            List.of(new AdjustStockCommand.Line(shirt.getId(), dec("3"), dec("0")))), ACTOR);
        var empty = products.get(10, shirt.getId());
        assertRejected("productId: variantParentInUse", () -> variants.create(command(empty, ATTRIBUTES, everyCombination()), ACTOR));
    }

    @Test
    void anotherCompanyNeitherSeesNorExtendsThem() {
        var parent = withEveryVariant();
        var foreign = new CreateVariantsCommand(20, parent.getId(), parent.getVersion(), ATTRIBUTES, everyCombination(), true,
            ProductTracking.NONE, dec("2"));
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(ServiceException.class, () -> variants.create(foreign, ACTOR)).getCode());
        assertEquals(0, products.list(new ProductQuery(20, 0, 100, "", "", null, null, null, ProductSort.NAME_ASC, false, parent.getId(),
            VariantFilter.ALL), (product, count) -> product).totalElements());
    }

    private static CreateProductCommand parentValues(String name, ProductStatus status, boolean forSale) {
        var base = untracked(10, name, "CAM");
        return new CreateProductCommand(10, base.type(), name, "CAM", base.categoryId(), null, null, base.unit(), null, base.cost(),
            base.price(), base.taxRate(), base.taxExempt(), false, null, null, null, null, null, null, status, forSale, false, null, null);
    }

    private Product update(Product parent, CreateProductCommand values) {
        return products.update(new UpdateProductCommand(parent.getId(), parent.getVersion(), values), ACTOR);
    }

    @Test
    void theParentIsNeverForSaleAndItsNameAndDeactivationReachTheVariants() {
        var parent = variants.create(command(shirt(10), ATTRIBUTES, List.of(variant("S", "Rojo"), variant("M", "Rojo"))), ACTOR);
        assertRejected("availableForSale: notWithVariants", () -> update(parent, parentValues("Camiseta", ProductStatus.ACTIVE, true)));
        jdbc.update("UPDATE products SET name = 'La favorita' WHERE sku = 'CAM-02'");

        var renamed = update(parent, parentValues("Polo", ProductStatus.ACTIVE, false));
        assertEquals(List.of("La favorita", "Polo - S / Rojo"), names(variantsOf(parent)));

        var inactive = update(renamed, parentValues("Polo", ProductStatus.INACTIVE, false));
        assertTrue(variantsOf(parent).stream().allMatch(variant -> variant.getStatus() == ProductStatus.INACTIVE));
        update(inactive, parentValues("Polo", ProductStatus.ACTIVE, false));
        assertTrue(variantsOf(parent).stream().allMatch(variant -> variant.getStatus() == ProductStatus.INACTIVE),
            "each one is activated again on its own");
    }

    @Test
    void theListGroupsThemAndTheCodesGoStraightToTheVariant() {
        var parent = withEveryVariant();
        products.create(tracked(10, "Gorra", "GOR", "5", "1"), ACTOR);

        assertEquals(List.of("Camiseta", "Gorra"), names(list("", "", null, null, VariantFilter.GROUPED)));
        assertEquals(7, list("", "", null, null, VariantFilter.SELLABLE).size());
        assertEquals(8, list("", "", null, null, VariantFilter.ALL).size());
        assertTrue(list("", "", null, null, VariantFilter.SELLABLE).stream().noneMatch(Product::hasVariants));

        for (String shared : List.of("camiseta", "cam", "tecnologia")) {
            assertTrue(list(shared, "", null, null, VariantFilter.GROUPED).stream().noneMatch(found -> found.getParentId() != null), shared);
        }
        assertEquals(List.of("Camiseta"), names(list("cam", "", null, null, VariantFilter.GROUPED)));
        assertEquals(List.of("Camiseta - L / Rojo", "Camiseta - M / Rojo", "Camiseta - S / Rojo"),
            names(list("rojo", "", null, null, VariantFilter.GROUPED)));
        assertEquals(List.of("CAM-03"), list("cam-03", "", null, null, VariantFilter.GROUPED).stream().map(Product::getSku).toList());
        assertEquals(List.of("CAM-03"), list("", "CAM-03", null, null, VariantFilter.GROUPED).stream().map(Product::getSku).toList());
        // The parent has no stock to filter by.
        assertEquals(7, list("", "", StockStatus.AVAILABLE, null, VariantFilter.GROUPED).size());

        var counts = products.list(new ProductQuery(10, 0, 100, "", "", null, null, null, ProductSort.NAME_ASC, false, null,
            VariantFilter.GROUPED), (product, count) -> product.getName() + " " + count).items();
        assertEquals(List.of("Camiseta 6", "Gorra 0"), counts);
        assertEquals(new ProductSummary(7, 7, 0, 0), products.getSummary(10), "the parent does not count");
        assertEquals(6, variantsOf(parent).size());
    }
}
