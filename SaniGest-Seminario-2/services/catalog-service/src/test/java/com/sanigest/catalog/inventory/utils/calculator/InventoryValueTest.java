package com.sanigest.catalog.inventory.utils.calculator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.catalog.inventory.utils.calculator.InventoryValue.Change;
import com.sanigest.catalog.inventory.utils.calculator.InventoryValue.Sold;

import java.math.BigDecimal;
import java.util.List;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

class InventoryValueTest {

    private static final InventoryValue EMPTY = stock("0", "0.00", "0");

    /** Golden case "Moving average". */
    @Test
    void theAverageMovesWithEachPurchaseAndTheSaleGoesOutAtIt() {
        var bought = EMPTY.receive(dec("30"), dec("1050000.00")).after().receive(dec("20"), dec("720000.00")).after();
        assertEquals("35400.000000", bought.average().toString());

        var sale = bought.issue(dec("3"));
        assertEquals("-106200.00", sale.value().toString());
        assertEquals("35400.000000", sale.unitCost().toString());
        assertStock("47 1663800.00 35400.000000", sale.after());
    }

    /** Golden case of rounding: 3 units for 100.00, sold one by one. */
    @Test
    void theLastUnitTakesWhatIsLeft() {
        var first = EMPTY.receive(dec("3"), dec("100.00")).after().issue(dec("1"));
        var second = first.after().issue(dec("1"));
        var third = second.after().issue(dec("1"));
        assertEquals(List.of("-33.33", "-33.34", "-33.33"),
            List.of(first.value().toString(), second.value().toString(), third.value().toString()));
        assertStock("0 0.00 33.330000", third.after());
    }

    /** 2 at 10 go out without being there; 5 come in at 12: the 2 owed cost 4 more than what was charged. */
    @Test
    void whatComesInFirstCoversWhatIsOwedAndTheDifferenceIsNotStock() {
        var sold = stock("1", "10.00", "10").issue(dec("3"));
        assertEquals("-30.00", sold.value().toString());
        assertStock("-2 -20.00 10", sold.after());

        var part = sold.after().receive(dec("1"), dec("12.00"));
        assertEquals("2.00 10.00", part.difference() + " " + part.value());
        assertStock("-1 -10.00 10", part.after());

        var all = sold.after().receive(dec("5"), dec("60.00"));
        assertEquals("4.00 56.00 12.000000", all.difference() + " " + all.value() + " " + all.unitCost());
        assertStock("3 36.00 12.000000", all.after());
        // Cheaper than expected: the sales get the difference back.
        assertEquals("-10.00", sold.after().receive(dec("2"), dec("10.00")).difference().toString());
    }

    /** The cents are not lost when several warehouses share the change. */
    @Test
    void aRevaluationIsSplitAmongTheWarehouses() {
        var changes = stock("3", "30.00", "10").revalued(dec("43.33"), List.of(dec("1"), dec("1"), dec("1")));
        assertEquals(List.of("33.33", "33.33", "33.33"),
            changes.stream().map(change -> change.value().toString()).toList());
        assertStock("3 129.99 43.33", changes.getLast().after());

        var down = stock("3", "100.00", "33.333333").revalued(dec("0.00"), List.of(dec("5"), dec("-2")));
        assertEquals(List.of("-166.67", "66.67"), down.stream().map(change -> change.value().toString()).toList());
        assertStock("3 0.00 0.00", down.getLast().after());

        // One in transit: its share goes with the warehouses', or with the only one if none has units.
        var transit = stock("3", "30.00", "10").revalued(dec("20.00"), List.of(dec("1"), dec("1")));
        assertEquals(List.of("15.00", "15.00"), transit.stream().map(change -> change.value().toString()).toList());
        assertStock("3 60.00 20.00", stock("3", "30.00", "10").revalued(dec("20.00"), List.of(dec("0"))).getLast().after());
    }

    @Test
    void withoutUnitsTheLastAverageIsKept() {
        var empty = stock("0", "0.00", "7.5");
        assertEquals("15.00", empty.costOf(dec("2")).toString());
        assertEquals("-15.00", empty.issue(dec("2")).value().toString());
        var nothing = empty.issue(dec("0"));
        assertStock("0 0.00 7.5", nothing.after());
        assertEquals("0.00 7.5", nothing.value() + " " + nothing.unitCost());
    }

    /** 3 units sold for 100.00: returned one by one they cost, in all, the same 100.00. */
    @Test
    void whatTheCustomerReturnsCostsWhatItCostWhenSold() {
        var now = stock("10", "500.00", "50");
        assertEquals("33.33", now.costOfReturn(dec("1"), sold("3", "100.00", "0")).toString());
        assertEquals("33.34", now.costOfReturn(dec("1"), sold("3", "100.00", "1")).toString());
        assertEquals("33.33", now.costOfReturn(dec("1"), sold("3", "100.00", "2")).toString());
        // One more than what the sale took out of the stock, and a sale that is not known: at the average.
        assertEquals("83.33", now.costOfReturn(dec("2"), sold("3", "100.00", "2")).toString());
        assertEquals("50.00", now.costOfReturn(dec("1"), sold("3", "100.00", "4")).toString());
        assertEquals("50.00", now.costOfReturn(dec("1"), null).toString());
        assertEquals("50.00", now.costOfReturn(dec("1"), sold("0", "0.00", "0")).toString());
    }

    record Step(boolean incoming, BigDecimal units, BigDecimal cost) {}

    @Property
    void unitsAndValueAlwaysAgree(@ForAll("steps") List<Step> steps) {
        var stock = EMPTY;
        BigDecimal units = BigDecimal.ZERO;
        BigDecimal value = BigDecimal.ZERO;
        BigDecimal bought = BigDecimal.ZERO;
        BigDecimal charged = BigDecimal.ZERO;
        for (Step step : steps) {
            Change change = step.incoming() ? stock.receive(step.units(), step.cost()) : stock.issue(step.units());
            stock = change.after();
            units = step.incoming() ? units.add(step.units()) : units.subtract(step.units());
            value = value.add(change.value());
            if (step.incoming()) bought = bought.add(step.cost());
            charged = charged.add(change.difference()).subtract(step.incoming() ? BigDecimal.ZERO : change.value());

            assertEquals(0, units.compareTo(stock.quantity()));
            assertEquals(0, value.compareTo(stock.value()));
            assertTrue(stock.value().signum() * stock.quantity().signum() >= 0, stock::toString);
            assertTrue(stock.quantity().signum() != 0 || stock.value().signum() == 0, stock::toString);
            assertTrue(stock.average().signum() >= 0, stock::toString);
        }
        // Everything that was paid is either in the stock or in the cost of sales.
        assertEquals(0, bought.compareTo(stock.value().add(charged)));
    }

    @Provide
    Arbitrary<List<Step>> steps() {
        var units = Arbitraries.bigDecimals().between(dec("0.0001"), dec("50")).ofScale(4);
        var cost = Arbitraries.bigDecimals().between(BigDecimal.ZERO, dec("5000")).ofScale(2);
        return Combinators.combine(Arbitraries.of(true, false), units, cost).as(Step::new).list().ofMaxSize(30);
    }

    private static void assertStock(String expected, InventoryValue stock) {
        assertEquals(expected, stock.quantity() + " " + stock.value() + " " + stock.average());
    }

    private static InventoryValue stock(String quantity, String value, String average) {
        return new InventoryValue(dec(quantity), dec(value), dec(average));
    }

    private static Sold sold(String quantity, String cost, String returned) {
        return new Sold(dec(quantity), dec(cost), dec(returned));
    }

    private static BigDecimal dec(String value) {
        return new BigDecimal(value);
    }
}
