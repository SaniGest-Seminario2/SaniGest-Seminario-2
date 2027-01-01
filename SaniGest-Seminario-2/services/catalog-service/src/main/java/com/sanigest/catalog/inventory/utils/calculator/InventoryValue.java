package com.sanigest.catalog.inventory.utils.calculator;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * What a product's stock is worth at the moving average cost, all its warehouses together. Pure code.
 * <p>
 * The units going out are worth their share of the value, which is the quantity at the average without rounding it first: the
 * value never becomes negative while there are units, and the last ones take what is left.
 *
 * @param quantity total units; negative if the company sells what it does not have
 * @param value    negative with negative units: what was charged to the sales for goods that had not come in
 * @param average  unit cost; with no units, the last one there was
 */
public record InventoryValue(BigDecimal quantity, BigDecimal value, BigDecimal average) {

    private static final int MONEY_SCALE = 2;
    private static final int AVERAGE_SCALE = 6;
    private static final BigDecimal NOTHING = BigDecimal.ZERO.setScale(MONEY_SCALE);

    /**
     * @param value      what the stock gained, or lost if it is negative
     * @param unitCost   that of the units that moved
     * @param difference what the units owed ended up costing over what was charged when they went out; it can be negative. It
     *                   belongs to the cost of sales, not to the stock: {@code value} does not include it
     */
    public record Change(InventoryValue after, BigDecimal value, BigDecimal unitCost, BigDecimal difference) {}

    /** What is known of the sale that a customer returns: its units and their cost, and the units already returned. */
    public record Sold(BigDecimal quantity, BigDecimal cost, BigDecimal returned) {}

    /** Units going in that cost {@code cost} in all. They first cover the ones owed. */
    public Change receive(BigDecimal units, BigDecimal cost) {
        BigDecimal difference = NOTHING;
        if (quantity.signum() < 0) {
            BigDecimal owed = quantity.negate();
            BigDecimal covered = units.min(owed);
            difference = share(cost, covered, units).subtract(share(value.negate(), covered, owed));
        }
        return change(units, cost.subtract(difference), unitCost(cost, units), difference);
    }

    /** Units going out. Beyond those there are, they go out at the last average. */
    public Change issue(BigDecimal units) {
        BigDecimal available = quantity.max(BigDecimal.ZERO);
        BigDecimal cost;
        if (units.signum() == 0) {
            cost = NOTHING;
        } else if (units.compareTo(available) < 0) {
            cost = share(value, units, quantity);
        } else {
            BigDecimal all = available.signum() == 0 ? NOTHING : value;
            cost = all.add(roundToCents(units.subtract(available).multiply(average)));
        }
        return change(units.negate(), cost.negate(), unitCost(cost, units), NOTHING);
    }

    /**
     * Every unit becomes worth {@code unitCost}. The change is split among the warehouses that have units, and the parts add
     * up to it.
     *
     * @param onHand units of each warehouse, one at least. What is in transit is in none of them: its share goes with theirs
     */
    public List<Change> revalued(BigDecimal unitCost, List<BigDecimal> onHand) {
        BigDecimal gained = roundToCents(quantity.multiply(unitCost)).subtract(value);
        var changes = new ArrayList<Change>();
        BigDecimal placed = onHand.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal units = BigDecimal.ZERO;
        BigDecimal given = NOTHING;
        for (BigDecimal warehouse : onHand) {
            units = units.add(warehouse);
            BigDecimal upTo = placed.signum() == 0 ? gained : share(gained, units, placed);
            changes.add(new Change(new InventoryValue(quantity, value.add(upTo), unitCost), upTo.subtract(given), unitCost, NOTHING));
            given = upTo;
        }
        return changes;
    }

    /** Units that change place inside the company. */
    public Change unchanged() {
        return new Change(this, NOTHING, average, NOTHING);
    }

    /** What some units cost if nobody says it: the average. */
    public BigDecimal costOf(BigDecimal units) {
        return quantity.signum() > 0 ? share(value, units, quantity) : roundToCents(units.multiply(average));
    }

    /**
     * What the units of a sale returned by the customer cost: the same as when they went out. Those that the sale did not
     * take out of the stock, and those of a sale without a known cost, at the average.
     *
     * @param sold {@code null}: not known
     */
    public BigDecimal costOfReturn(BigDecimal units, Sold sold) {
        if (sold == null || sold.quantity().signum() <= 0) return costOf(units);
        BigDecimal known = units.min(sold.quantity().subtract(sold.returned())).max(BigDecimal.ZERO);
        BigDecimal before = share(sold.cost(), sold.returned().min(sold.quantity()), sold.quantity());
        BigDecimal upTo = share(sold.cost(), sold.returned().add(known).min(sold.quantity()), sold.quantity());
        return upTo.subtract(before).add(costOf(units.subtract(known)));
    }

    private Change change(BigDecimal units, BigDecimal gained, BigDecimal unitCost, BigDecimal difference) {
        BigDecimal left = quantity.add(units);
        BigDecimal worth = value.add(gained);
        BigDecimal cost = left.signum() > 0 ? unitCost(worth, left) : average;
        return new Change(new InventoryValue(left, worth, cost), gained, unitCost, difference);
    }

    private BigDecimal unitCost(BigDecimal total, BigDecimal units) {
        return units.signum() == 0 ? average : total.divide(units, AVERAGE_SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal share(BigDecimal total, BigDecimal part, BigDecimal whole) {
        return total.multiply(part).divide(whole, MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal roundToCents(BigDecimal amount) {
        return amount.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }
}
