package com.sanigest.catalog.policy;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sanigest.catalog.dtos.command.SavePriceListCommand;
import com.sanigest.catalog.dtos.view.PriceList;
import com.sanigest.catalog.dtos.view.PriceListItem;
import com.sanigest.catalog.enums.category.CustomerCategory;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class PriceListPolicyTest {

    private static final UUID PRODUCT = UUID.randomUUID();
    private static final UUID CATEGORY = UUID.randomUUID();
    private static final PriceList OTHER = new PriceList(UUID.randomUUID(), 10, "Mayoristas", true, null, null, 0,
        List.of(CustomerCategory.WHOLESALE), List.of(), 0, 0);

    private static BigDecimal dec(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    private static PriceListItem item(UUID product, UUID category, String price, String percent, String minimum) {
        return new PriceListItem(product, category, dec(price), dec(percent), dec(minimum));
    }

    private static SavePriceListCommand command(String name, List<CustomerCategory> categories, PriceListItem... items) {
        return new SavePriceListCommand(10, name, true, null, null, categories, List.of(items));
    }

    private static void check(SavePriceListCommand values) {
        PriceListPolicy.check(values, List.of(OTHER), Set.of(PRODUCT), Set.of(CATEGORY));
    }

    private static String problems(SavePriceListCommand values) {
        return assertThrows(ServiceException.class, () -> check(values)).getMessage();
    }

    @Test
    void acceptsTheSameItemFromDifferentQuantities() {
        assertDoesNotThrow(() -> check(command("Especial", List.of(CustomerCategory.CORPORATE), item(PRODUCT, null, "10.00", null, "0"),
            item(PRODUCT, null, null, "-100", "10"), item(null, CATEGORY, null, "1000", "0"))));
    }

    @Test
    void theNameAndTheCategoryOfCustomersBelongToOneList() {
        assertEquals("customerCategories[1]: priceListCategoryTaken; name: priceListNameTaken",
            problems(command("MAYORISTAS", List.of(CustomerCategory.REGULAR, CustomerCategory.WHOLESALE))));
    }

    @Test
    void theDatesGoInOrder() {
        var date = LocalDate.of(2026, 12, 20);
        assertEquals("validFrom: fromAfterTo",
            problems(new SavePriceListCommand(10, "Navidad", true, date, date.minusDays(1), List.of(), List.of())));
    }

    @Test
    void eachPriceSaysOneThingOfOneItem() {
        assertEquals("items[0].fixedPrice: priceListItemValue; items[0].productId: priceListItemTarget",
            problems(command("X", List.of(), item(null, null, null, null, "0"))));
        assertEquals("items[0].fixedPrice: priceListItemValue; items[0].productId: priceListItemTarget",
            problems(command("X", List.of(), item(PRODUCT, CATEGORY, "1.00", "5", "0"))));
        assertEquals("items[1].minQuantity: priceListItemRepeated",
            problems(command("X", List.of(), item(PRODUCT, null, "1.00", null, "10"), item(PRODUCT, null, null, "5", "10.00"))));
        assertEquals("items[0].percent: priceListPercentRange",
            problems(command("X", List.of(), item(PRODUCT, null, null, "-100.01", "0"))));
    }

    @Test
    void theItemsAreTheCompanys() {
        assertEquals("items[0].productId: productNotFound; items[1].categoryId: categoryNotFound",
            problems(command("X", List.of(), item(CATEGORY, null, "1.00", null, "0"), item(null, PRODUCT, "1.00", null, "0"))));
    }
}
