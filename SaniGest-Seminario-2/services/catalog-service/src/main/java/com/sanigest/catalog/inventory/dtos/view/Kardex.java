package com.sanigest.catalog.inventory.dtos.view;

import com.sanigest.catalog.inventory.enums.type.StockMovementKind;
import com.sanigest.paging.PageResult;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Valued history of a product by business date, from oldest to most recent.
 *
 * @param opening before the range
 * @param closing at its end
 * @param costs   whoever reads it can see them; without them, they are all {@code null}
 */
public record Kardex(PageResult<Entry> page, Balance opening, Balance closing, boolean costs) {

    /** @param value {@code null} for a single warehouse: the average is of the whole company */
    public record Balance(BigDecimal quantity, BigDecimal value) {

        Balance withoutCosts() {
            return new Balance(quantity, null);
        }
    }

    /**
     * @param quantity       signed: what really moved
     * @param unitCost       {@code null} from before the stock had a value, like {@code value}
     * @param costDifference {@code null} if there is none
     * @param balance        after the movement
     * @param notes          of the adjustment or the revaluation
     */
    public record Entry(long id, LocalDate date, StockMovementKind kind, StockEntry.Document document, UUID warehouseId,
            String warehouseCode, BigDecimal quantity, BigDecimal missing, BigDecimal unitCost, BigDecimal value,
            BigDecimal costDifference, Balance balance, String notes) {

        Entry withoutCosts() {
            return new Entry(id, date, kind, document, warehouseId, warehouseCode, quantity, missing, null, null, null,
                balance.withoutCosts(), notes);
        }
    }

    public Kardex withoutCosts() {
        return new Kardex(new PageResult<>(page.items().stream().map(Entry::withoutCosts).toList(), page.page(), page.size(),
            page.totalElements(), page.totalPages()), opening.withoutCosts(), closing.withoutCosts(), false);
    }
}
