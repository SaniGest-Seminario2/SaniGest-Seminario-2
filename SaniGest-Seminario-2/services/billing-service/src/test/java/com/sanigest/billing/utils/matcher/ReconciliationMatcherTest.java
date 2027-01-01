package com.sanigest.billing.utils.matcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sanigest.billing.utils.matcher.ReconciliationMatcher.Item;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class ReconciliationMatcherTest {

    private static Item item(String date, String amount, String reference) {
        return new Item(UUID.randomUUID(), LocalDate.parse(date), new BigDecimal(amount), reference);
    }

    private static Map<UUID, UUID> suggest(List<Item> lines, List<Item> movements) {
        return ReconciliationMatcher.suggest(lines, movements);
    }

    @Test
    void onlyEqualAmountsWithTheSameSignWithinTheWindow() {
        var line = item("2026-12-15", "1000", "");
        for (String date : List.of("2026-11-15", "2026-12-15", "2026-12-20")) {
            var movement = item(date, "1000.00", null);
            assertEquals(Map.of(line.id(), movement.id()), suggest(List.of(line), List.of(movement)), date);
        }
        assertEquals(Map.of(), suggest(List.of(line), List.of(item("2026-11-14", "1000.00", null),
            item("2026-12-21", "1000.00", null), item("2026-12-15", "-1000.00", null), item("2026-12-15", "999.99", null))));
    }

    @Test
    void theReferenceDecidesBeforeTheDate() {
        var first = item("2026-12-15", "500.00", "TRF 000451823");
        var second = item("2026-12-15", "500.00", "");
        var other = item("2026-12-15", "500.00", "778899");
        var referenced = item("2026-12-01", "500.00", "451823");
        assertEquals(Map.of(first.id(), referenced.id(), second.id(), other.id()),
            suggest(List.of(first, second), List.of(other, referenced)));
        // "12" does not distinguish anything: the date decides.
        var vague = item("2026-12-15", "80.00", "12");
        var sameDay = item("2026-12-15", "80.00", "99");
        assertEquals(Map.of(vague.id(), sameDay.id()), suggest(List.of(vague), List.of(item("2026-12-02", "80.00", "12"), sameDay)));
    }

    @Test
    void aMonthlyPaymentGoesWithTheOneOfItsDay() {
        var line = item("2026-12-05", "-300.00", "");
        var december = item("2026-12-05", "-300.00", null);
        assertEquals(Map.of(line.id(), december.id()), suggest(List.of(line), List.of(item("2026-11-05", "-300.00", null), december)));
    }

    @Test
    void whatIsAmbiguousIsNotSuggested() {
        var line = item("2026-12-05", "300.00", "");
        assertEquals(Map.of(), suggest(List.of(line), List.of(item("2026-12-05", "300.00", null), item("2026-12-05", "300.00", null))));
        assertEquals(Map.of(), suggest(List.of(line, item("2026-12-05", "300.00", "")), List.of(item("2026-12-05", "300.00", null))));
    }
}
