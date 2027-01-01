package com.sanigest.catalog.inventory.utils.calculator;

import com.sanigest.catalog.inventory.dtos.view.LotQuantity;
import com.sanigest.catalog.inventory.dtos.view.LotStock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Which lots the units of a movement leave or enter. What expires first goes out first (FEFO).
 * <p>
 * The {@code stock} always comes in that order: by expiry date, and at the end what does not expire.
 */
public final class LotAllocation {

    private LotAllocation() {}

    /** In the lots of {@code wanted}, in its order; what exceeds them, without a lot. */
    public static List<LotQuantity> allocateIncoming(BigDecimal units, List<LotQuantity> wanted) {
        var taking = new Taking(units);
        wanted.forEach(lot -> taking.take(lot.lot(), lot.quantity()));
        taking.take(LotQuantity.NONE, taking.left);
        return taking.toQuantities();
    }

    /**
     * From the lots of {@code wanted}, as far as they reach. Then, from what can be sold, by expiry date; then, from the expired;
     * and only if there is nothing else, from what other invoices set aside.
     *
     * @throws IllegalStateException if there are not so many units
     */
    public static List<LotQuantity> allocateOutgoing(BigDecimal units, List<LotQuantity> wanted, List<LotStock> stock,
        LocalDate today) {
        var taking = new Taking(units);
        for (var lot : wanted) {
            stock.stream().filter(lotStock -> lotStock.lot().equals(lot.lot())).findFirst()
                .ifPresent(lotStock -> taking.take(lotStock.lot(),
                    lot.quantity().min(taking.leftIn(lotStock, LotStock::onHand))));
        }
        stock.stream().filter(lotStock -> !lotStock.expired(today))
            .forEach(lotStock -> taking.take(lotStock.lot(), taking.leftIn(lotStock, LotStock::free)));
        stock.forEach(lotStock -> taking.take(lotStock.lot(), taking.leftIn(lotStock, LotStock::free)));
        stock.forEach(lotStock -> taking.take(lotStock.lot(), taking.leftIn(lotStock, LotStock::onHand)));
        if (taking.left.signum() > 0) {
            throw new IllegalStateException("The lots of the product do not add up to its stock");
        }
        return taking.toQuantities();
    }

    /** From the lots of {@code wanted} first, and only from what can be sold: it may be less than {@code units}. */
    public static List<LotQuantity> allocateSellable(BigDecimal units, List<LotQuantity> wanted, List<LotStock> stock,
        LocalDate today) {
        var taking = new Taking(units);
        var sellable = stock.stream().filter(lotStock -> !lotStock.expired(today)).toList();
        wanted.forEach(lot -> sellable.stream().filter(lotStock -> lotStock.lot().equals(lot.lot())).findFirst()
            .ifPresent(lotStock -> taking.take(lotStock.lot(),
                lot.quantity().min(taking.leftIn(lotStock, LotStock::free)))));
        sellable.forEach(lotStock -> taking.take(lotStock.lot(), taking.leftIn(lotStock, LotStock::free)));
        return taking.toQuantities();
    }

    /** What can be sold: neither expired nor set aside. */
    public static BigDecimal availableQuantity(List<LotStock> stock, LocalDate today) {
        return stock.stream().filter(lotStock -> !lotStock.expired(today)).map(LotStock::free)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static final class Taking {

        private final Map<String, BigDecimal> taken = new LinkedHashMap<>();
        private BigDecimal left;

        Taking(BigDecimal units) {
            left = units;
        }

        /** What this movement can still take from a lot. */
        BigDecimal leftIn(LotStock stock, Function<LotStock, BigDecimal> limit) {
            return limit.apply(stock).subtract(taken.getOrDefault(stock.lot(), BigDecimal.ZERO));
        }

        void take(String lot, BigDecimal most) {
            BigDecimal units = most.min(left);
            if (units.signum() <= 0) return;
            taken.merge(lot, units, BigDecimal::add);
            left = left.subtract(units);
        }

        List<LotQuantity> toQuantities() {
            return taken.entrySet().stream().map(entry -> new LotQuantity(entry.getKey(), entry.getValue())).toList();
        }
    }
}
