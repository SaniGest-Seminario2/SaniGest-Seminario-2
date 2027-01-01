package com.sanigest.catalog.service;

import static com.sanigest.catalog.support.ProductCommands.classified;
import static com.sanigest.catalog.support.ProductCommands.service;
import static com.sanigest.catalog.support.ProductCommands.untracked;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.dtos.command.SaveBrandCommand;
import com.sanigest.catalog.dtos.command.SaveCategoryCommand;
import com.sanigest.catalog.dtos.command.UpdateProductCommand;
import com.sanigest.catalog.dtos.query.ProductQuery;
import com.sanigest.catalog.dtos.view.ProductCategory;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.category.SystemCategory;
import com.sanigest.catalog.enums.sort.ProductSort;
import com.sanigest.catalog.enums.type.CategoryKind;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Categories and brands of a company, and the products that use them, in PostgreSQL. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class CategoryServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID TECHNOLOGY = SystemCategory.TECHNOLOGY.idFor(10);
    private static final UUID OTHER = SystemCategory.OTHER.idFor(10);

    @Autowired private CategoryService categories;
    @Autowired private BrandService brands;
    @Autowired private ProductService products;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void clean() {
        jdbc.update("TRUNCATE products, product_categories, product_brands, warehouses, product_sku_counters, outbox_events CASCADE");
    }

    private ProductCategory create(String name, UUID parentId, CategoryKind kind) {
        return categories.create(new SaveCategoryCommand(10, name, parentId, kind, true));
    }

    private ProductCategory save(ProductCategory category, String name, boolean active) {
        return categories.update(category.id(), new SaveCategoryCommand(10, name, category.parentId(), category.kind(), active),
            category.version());
    }

    private ProductCategory reload(UUID id) {
        return categories.list(10).stream().filter(category -> category.id().equals(id)).findFirst().orElseThrow();
    }

    private static void assertRejected(ErrorCode code, String message, Executable action) {
        var exception = assertThrows(ServiceException.class, action);
        assertEquals(code, exception.getCode());
        assertEquals(message, exception.getMessage());
    }

    @Test
    void everyCompanyStartsWithTheSystemCategoriesAndGrowsItsOwnTree() {
        create("Portátiles", TECHNOLOGY, CategoryKind.PRODUCT);
        create("Accesorios", TECHNOLOGY, CategoryKind.PRODUCT);
        categories.create(new SaveCategoryCommand(20, "Ferretería", null, CategoryKind.PRODUCT, true));

        assertEquals(List.of("FOOD_AND_BEVERAGES", "CONSULTING", "MAINTENANCE", "OFFICE_SUPPLIES", "MERCHANDISE", "OTHER",
            "PROFESSIONAL_SERVICES", "TECHNOLOGY", "Accesorios", "Portátiles"),
            categories.list(10).stream().map(ProductCategory::nameOrCode).toList());
        assertEquals(9, categories.list(20).size());
    }

    @Test
    void simultaneousFirstUsesAddTheSystemCategoriesOnce() throws Exception {
        var ready = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(6)) {
            var results = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 6; i++) {
                results.add(pool.submit(() -> {
                    ready.await();
                    return categories.list(10).size();
                }));
            }
            ready.countDown();
            for (var result : results) assertEquals(SystemCategory.values().length, result.get());
        }
    }

    @Test
    void aRenamedSystemCategoryKeepsItsCodeAndCanGoBackToItsName() {
        categories.list(10);
        var renamed = save(reload(TECHNOLOGY), "Equipos", true);
        assertEquals("Equipos", renamed.name());
        assertEquals(SystemCategory.TECHNOLOGY, renamed.systemCode());
        create("Tecnología", null, CategoryKind.PRODUCT);
        assertRejected(ErrorCode.INVALID_ARGUMENT, "name: categoryNameTaken", () -> save(renamed, null, true));
        assertRejected(ErrorCode.ALREADY_EXISTS, "The category was changed by another user",
            () -> save(renamed.version() == 0 ? renamed : stale(renamed), "Otra", true));
    }

    private static ProductCategory stale(ProductCategory category) {
        return new ProductCategory(category.id(), category.companyId(), category.systemCode(), category.name(), category.parentId(),
            category.kind(), category.active(), category.version() - 1);
    }

    /** What already used them keeps working; nothing new can. */
    @Test
    void deactivatingACategoryTakesItsSubcategoriesWithIt() {
        var laptops = create("Portátiles", TECHNOLOGY, CategoryKind.PRODUCT);
        var command = classified(untracked(10, "Laptop", "LAP"), laptops.id(), null);
        var laptop = products.create(command, ACTOR);

        save(reload(TECHNOLOGY), null, false);
        assertEquals(false, reload(laptops.id()).active());
        assertDoesNotThrow(() -> products.update(new UpdateProductCommand(laptop.getId(), laptop.getVersion(), command), ACTOR));
        assertRejected(ErrorCode.INVALID_ARGUMENT, "categoryId: categoryInactive",
            () -> products.create(classified(untracked(10, "Otra", "OTR"), laptops.id(), null), ACTOR));
        assertRejected(ErrorCode.INVALID_ARGUMENT, "parentId: categoryParentInactive",
            () -> save(reload(laptops.id()), "Portátiles", true));

        save(reload(TECHNOLOGY), null, true);
        assertEquals(false, reload(laptops.id()).active());
    }

    @Test
    void aProductOnlyTakesACategoryOfItsCompanyAndType() {
        categories.list(20);
        assertRejected(ErrorCode.INVALID_ARGUMENT, "categoryId: categoryNotFound", () -> products.create(
            classified(untracked(10, "A", "A"), SystemCategory.OTHER.idFor(20), null), ACTOR));
        assertRejected(ErrorCode.INVALID_ARGUMENT, "categoryId: categoryTypeMismatch",
            () -> products.create(classified(service(10, "A", "A"), TECHNOLOGY, null), ACTOR));
        var rows = List.of(untracked(10, "A", "A"), classified(service(10, "B", "B"), TECHNOLOGY, UUID.randomUUID()));
        assertRejected(ErrorCode.INVALID_ARGUMENT, "rows[1].categoryId: categoryTypeMismatch",
            () -> products.importAll(10, rows, ACTOR, true));

        products.create(classified(service(10, "A", "A"), OTHER, null), ACTOR);
        assertRejected(ErrorCode.INVALID_ARGUMENT, "kind: categoryKindInUse", () -> categories.update(OTHER,
            new SaveCategoryCommand(10, null, null, CategoryKind.PRODUCT, true), 0));
    }

    /** Not even knowing its id. */
    @Test
    void aCompanyCannotReachTheCategoriesOrBrandsOfAnother() {
        var laptops = create("Portátiles", TECHNOLOGY, CategoryKind.PRODUCT);
        var brand = brands.create(new SaveBrandCommand(10, "Dell", true));
        categories.list(20);
        assertRejected(ErrorCode.NOT_FOUND, "categoryNotFound", () -> categories.update(laptops.id(),
            new SaveCategoryCommand(20, "X", null, CategoryKind.PRODUCT, true), 0));
        assertRejected(ErrorCode.INVALID_ARGUMENT, "parentId: categoryNotFound",
            () -> categories.create(new SaveCategoryCommand(20, "X", TECHNOLOGY, CategoryKind.PRODUCT, true)));
        assertRejected(ErrorCode.NOT_FOUND, "brandNotFound",
            () -> brands.update(brand.id(), new SaveBrandCommand(20, "X", true), 0));
        assertEquals(List.of(), brands.list(20));
        assertRejected(ErrorCode.INVALID_ARGUMENT, "brandId: brandNotFound", () -> products.create(
            classified(untracked(20, "A", "A"), SystemCategory.OTHER.idFor(20), brand.id()), ACTOR));
        var product = products.create(untracked(20, "A", "A"), ACTOR);
        for (String change : List.of("category_id = '" + laptops.id() + "'", "brand_id = '" + brand.id() + "'")) {
            assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("UPDATE products SET " + change + " WHERE id = ?", product.getId()), change);
        }
    }

    @Test
    void aBrandIsUniqueWithoutAccentsOrCaseAndIsDeactivated() {
        var nestle = brands.create(new SaveBrandCommand(10, "Nestlé", true));
        assertRejected(ErrorCode.INVALID_ARGUMENT, "name: brandNameTaken",
            () -> brands.create(new SaveBrandCommand(10, "NESTLE", true)));
        assertDoesNotThrow(() -> brands.create(new SaveBrandCommand(20, "Nestle", true)));

        var inactive = brands.update(nestle.id(), new SaveBrandCommand(10, "Nestlé", false), 0);
        assertEquals(1, inactive.version());
        assertRejected(ErrorCode.ALREADY_EXISTS, "The brand was changed by another user",
            () -> brands.update(nestle.id(), new SaveBrandCommand(10, "Otra", true), 0));
        assertRejected(ErrorCode.INVALID_ARGUMENT, "brandId: brandInactive",
            () -> products.create(classified(untracked(10, "A", "A"), OTHER, nestle.id()), ACTOR));
    }

    /** By the category, by the one it is inside in any language, and by the brand. */
    @Test
    void theListIsSearchedByCategoryAndBrand() {
        var laptops = create("Portátiles", TECHNOLOGY, CategoryKind.PRODUCT);
        var brand = brands.create(new SaveBrandCommand(10, "Lenovo", true));
        products.create(classified(untracked(10, "ThinkPad", "THI"), laptops.id(), brand.id()), ACTOR);
        products.create(untracked(10, "Papel", "PAP"), ACTOR);
        for (String text : List.of("portatil", "tecnologia", "TECHNOLOGY", "lenovo")) {
            assertEquals(List.of("ThinkPad"), products.list(new ProductQuery(10, 0, 20, text, "", null, null, null,
                ProductSort.NAME_ASC, false), Product::getName).items(), text);
        }
    }
}
