package com.sanigest.purchasing.utils.calculator;

import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.embeddable.PurchaseLine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * What the goods of a purchase cost: the amount of their lines without ITBIS plus what is not recovered from the DGII
 * ({@code PurchaseTaxes.extraCost}), split by the amount of each line. Every split is the difference between what
 * corresponds up to a point and up to the previous one: the parts are never negative and add up to the total to the cent.
 */
public final class PurchaseCosts {

    private PurchaseCosts() {}

    /** Cost of all that was bought of each product. */
    public static Map<UUID, BigDecimal> byProduct(Purchase purchase) {
        Map<UUID, BigDecimal> costs = new HashMap<>();
        BigDecimal extra = purchase.getTaxes().extraCost();
        BigDecimal net = purchase.getNetAmount();
        BigDecimal upTo = PurchaseCalculator.ZERO;
        PurchaseLine last = purchase.getLines().getLast();
        for (PurchaseLine line : purchase.getLines()) {
            BigDecimal amount = line.getSubtotal().subtract(line.getDiscount());
            // All free, but with taxes: there is nothing to split them by.
            BigDecimal share = net.signum() == 0 ? (line == last ? extra : PurchaseCalculator.ZERO)
                : costBetween(extra, upTo, upTo.add(amount), net);
            upTo = upTo.add(amount);
            costs.merge(line.getProductId(), amount.add(share), BigDecimal::add);
        }
        return costs;
    }

    /**
     * Cost of what arrives in a reception.
     *
     * @param cost     that of all that was bought
     * @param ordered  units bought
     * @param before   units received before
     * @param quantity units that arrive now
     */
    public static BigDecimal receivedCost(BigDecimal cost, BigDecimal ordered, BigDecimal before, BigDecimal quantity) {
        return costBetween(cost, before, before.add(quantity), ordered);
    }

    private static BigDecimal costBetween(BigDecimal total, BigDecimal from, BigDecimal to, BigDecimal whole) {
        return share(total, to, whole).subtract(share(total, from, whole));
    }

    private static BigDecimal share(BigDecimal total, BigDecimal part, BigDecimal whole) {
        return total.multiply(part).divide(whole, 2, RoundingMode.HALF_UP);
    }
}
