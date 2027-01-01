package com.sanigest.catalog.policy;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sanigest.catalog.dtos.command.SaveCategoryCommand;
import com.sanigest.catalog.dtos.view.ProductCategory;
import com.sanigest.catalog.enums.category.SystemCategory;
import com.sanigest.catalog.enums.type.CategoryKind;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class CategoryPolicyTest {

    private static final ProductCategory TECHNOLOGY = system(SystemCategory.TECHNOLOGY, true);
    private static final ProductCategory OTHER = system(SystemCategory.OTHER, true);
    private static final ProductCategory MERCHANDISE = system(SystemCategory.MERCHANDISE, false);
    private static final ProductCategory LAPTOPS = new ProductCategory(UUID.randomUUID(), 10, null, "Portátiles", TECHNOLOGY.id(),
        CategoryKind.PRODUCT, true, 0);
    private static final List<ProductCategory> ALL = List.of(TECHNOLOGY, OTHER, MERCHANDISE, LAPTOPS);

    private static ProductCategory system(SystemCategory code, boolean active) {
        return new ProductCategory(code.idFor(10), 10, code, null, null, code.kind(), active, 0);
    }

    private static SaveCategoryCommand values(String name, ProductCategory parent, CategoryKind kind) {
        return new SaveCategoryCommand(10, name, parent == null ? null : parent.id(), kind, true);
    }

    private static void assertRejected(String message, ProductCategory current, SaveCategoryCommand values) {
        assertEquals(message, assertThrows(ServiceException.class,
            () -> CategoryPolicy.check(ALL, current, values, false)).getMessage());
    }

    @Test
    void aNameIsUniqueInItsParentWithoutAccentsOrCaseAndInEveryLanguage() {
        for (String taken : List.of("TECNOLOGIA", "technology")) {
            assertRejected("name: categoryNameTaken", null, values(taken, null, CategoryKind.PRODUCT));
        }
        assertRejected("name: categoryNameTaken", null, values("portatiles", TECHNOLOGY, CategoryKind.PRODUCT));
        assertDoesNotThrow(() -> CategoryPolicy.check(ALL, null, values("Portátiles", OTHER, CategoryKind.PRODUCT), false));
        assertDoesNotThrow(() -> CategoryPolicy.check(ALL, LAPTOPS, values("portatiles", TECHNOLOGY, CategoryKind.PRODUCT), false));
    }

    @Test
    void onlyASystemCategoryCanGoWithoutAName() {
        assertRejected("name: required", null, values(null, null, CategoryKind.PRODUCT));
        assertRejected("name: required", LAPTOPS, values(null, TECHNOLOGY, CategoryKind.PRODUCT));
        assertDoesNotThrow(() -> CategoryPolicy.check(ALL, TECHNOLOGY, values(null, null, CategoryKind.PRODUCT), false));
    }

    @Test
    void thereAreOnlyTwoLevels() {
        assertRejected("parentId: categoryParentIsSubcategory", null, values("Gamer", LAPTOPS, CategoryKind.PRODUCT));
        assertRejected("parentId: categoryParentIsSubcategory", OTHER, values("X", OTHER, CategoryKind.BOTH));
        assertRejected("parentId: categoryHasSubcategories", TECHNOLOGY, values(null, OTHER, CategoryKind.PRODUCT));
        assertRejected("parentId: categoryNotFound", null,
            new SaveCategoryCommand(10, "X", UUID.randomUUID(), CategoryKind.PRODUCT, true));
        assertRejected("parentId: categoryParentInactive", null, values("X", MERCHANDISE, CategoryKind.PRODUCT));
    }

    @Test
    void theKindFitsInTheParentAndKeepsWhatItAlreadyHas() {
        assertRejected("kind: categoryParentKind", null, values("Soporte", TECHNOLOGY, CategoryKind.SERVICE));
        assertRejected("kind: categoryParentKind", null, values("Soporte", TECHNOLOGY, CategoryKind.BOTH));
        assertDoesNotThrow(() -> CategoryPolicy.check(ALL, null, values("Soporte", OTHER, CategoryKind.SERVICE), false));
        assertRejected("kind: categoryKindInUse", TECHNOLOGY, values(null, null, CategoryKind.SERVICE));
        assertEquals("kind: categoryKindInUse", assertThrows(ServiceException.class,
            () -> CategoryPolicy.check(ALL, OTHER, values(null, null, CategoryKind.SERVICE), true)).getMessage());
    }
}
