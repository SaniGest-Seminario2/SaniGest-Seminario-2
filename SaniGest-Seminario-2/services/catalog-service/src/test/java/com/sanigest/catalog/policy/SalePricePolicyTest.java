package com.sanigest.catalog.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sanigest.catalog.dtos.view.ListPrice;
import com.sanigest.catalog.dtos.view.PriceList;
import com.sanigest.catalog.dtos.view.PriceListItem;
import com.sanigest.catalog.dtos.view.PricedProduct;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** Which price a customer pays for a laptop of 45,000. */
class SalePricePolicyTest {

    private static final LocalDate DATE = LocalDate.of(2026, 12, 20);
    private static final UUID PARENT = UUID.randomUUID();
    private static final UUID CATEGORY = UUID.randomUUID();
    private static final UUID MAIN_CATEGORY = UUID.randomUUID();
    private static final PricedProduct LAPTOP =
        new PricedProduct(UUID.randomUUID(), PARENT, CATEGORY, MAIN_CATEGORY, new BigDecimal("45000.00"));

    private static PriceListItem percent(UUID product, UUID category, String percent, String minimum) {
        return new PriceListItem(product, category, null, new BigDecimal(percent), new BigDecimal(minimum));
    }

    private static PriceListItem fixed(UUID product, UUID category, String price, String minimum) {
        return new PriceListItem(product, category, new BigDecimal(price), null, new BigDecimal(minimum));
    }

    private static PriceList list(String name, PriceListItem... items) {
        return list(name, true, null, null, items);
    }

    private static PriceList list(String name, boolean active, LocalDate from, LocalDate to, PriceListItem... items) {
        return new PriceList(UUID.randomUUID(), 10, name, active, from, to, 0, List.of(), List.of(items), items.length, 0);
    }

    /** The price, or {@code own} if no list has one. */
    private static String price(String quantity, PriceList... lists) {
        return SalePricePolicy.resolve(LAPTOP, new BigDecimal(quantity), DATE, List.of(lists)).map(ListPrice::unitPrice)
            .map(BigDecimal::toPlainString).orElse("own");
    }

    @Test
    void aDiscountFromTenUnitsStartsAtTheTenth() {
        var list = list("Volumen", percent(LAPTOP.id(), null, "-10", "10"));
        assertEquals("own", price("9", list));
        assertEquals("40500.00", price("10", list));
    }

    @Test
    void theLargestMinimumReachedDecidesWhateverTheOrder() {
        var list = list("Volumen", fixed(LAPTOP.id(), null, "38000.00", "50"), fixed(LAPTOP.id(), null, "44000.00", "0"),
            fixed(LAPTOP.id(), null, "40000.00", "10"));
        assertEquals("44000.00", price("9.9999", list));
        assertEquals("40000.00", price("49", list));
        assertEquals("38000.00", price("50", list));
    }

    @Test
    void theClosestToTheItemGoesFirstEvenWithASmallerMinimum() {
        var main = percent(null, MAIN_CATEGORY, "-40", "10");
        var category = percent(null, CATEGORY, "-30", "10");
        var parent = percent(PARENT, null, "-20", "5");
        var product = percent(LAPTOP.id(), null, "-10", "0");
        assertEquals("40500.00", price("10", list("Todo", main, category, parent, product)));
        assertEquals("36000.00", price("10", list("Todo", main, category, parent)));
        assertEquals("31500.00", price("10", list("Todo", main, category)));
        assertEquals("27000.00", price("10", list("Todo", main)));
    }

    @Test
    void theFirstListThatHasThePriceDecidesAndTheyNeverAddUp() {
        var ofTheCustomer = list("Del cliente", percent(LAPTOP.id(), null, "-5", "20"));
        var ofTheCategory = list("Mayoristas", percent(LAPTOP.id(), null, "-10", "0"));
        assertEquals("42750.00", price("20", ofTheCustomer, ofTheCategory));
        assertEquals("40500.00", price("19", ofTheCustomer, ofTheCategory));
    }

    @Test
    void aListOnlyCountsWhileItIsActiveAndOnItsDates() {
        var item = percent(LAPTOP.id(), null, "-10", "0");
        assertEquals("40500.00", price("1", list("Ese día", true, DATE, DATE, item)));
        assertEquals("own", price("1", list("Inactiva", false, null, null, item)));
        assertEquals("own", price("1", list("Después", true, DATE.plusDays(1), null, item)));
        assertEquals("own", price("1", list("Antes", true, null, DATE.minusDays(1), item)));
    }

    @Test
    void anItemWithoutCategoryOrParentIsNotTakenForAnother() {
        var loose = new PricedProduct(UUID.randomUUID(), null, null, null, new BigDecimal("10.05"));
        var list = list("Otros", percent(PARENT, null, "-10", "0"), percent(null, CATEGORY, "-10", "0"));
        assertEquals(true, SalePricePolicy.resolve(loose, BigDecimal.ONE, DATE, List.of(list)).isEmpty());
    }

    @Test
    void aPercentageRoundsToTheCent() {
        var cheap = new PricedProduct(UUID.randomUUID(), null, null, null, new BigDecimal("10.05"));
        var half = list("Mitad", percent(cheap.id(), null, "-50", "0"));
        assertEquals("5.03", SalePricePolicy.resolve(cheap, BigDecimal.ONE, DATE, List.of(half)).orElseThrow().unitPrice().toPlainString());
    }
}
