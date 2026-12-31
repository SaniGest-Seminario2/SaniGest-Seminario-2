package com.sanigest.catalog.support;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

/** Warehouses and stock by warehouse, for the tests. */
public final class StockChecks {

    private StockChecks() {}

    /** Every product that tracks stock has a level and its total is the sum plus what is in transit; the others have none. */
    public static void assertTotalsMatchLevels(JdbcTemplate jdbc) {
        assertEquals(List.of(), jdbc.queryForList("""
            SELECT p.sku || ': ' || coalesce(p.current_stock::text, 'none') || ' <> ' || coalesce(sum(l.on_hand)::text, 'none')
            FROM products p LEFT JOIN stock_levels l ON l.product_id = p.id AND l.company_id = p.company_id
            GROUP BY p.id HAVING p.current_stock IS DISTINCT FROM sum(l.on_hand) + p.in_transit""", String.class));
    }

    /** The movements of each product add up to the units of its warehouses and its value, with no value left if there are no units. */
    public static void assertHistoryAddsUp(JdbcTemplate jdbc) {
        assertEquals(List.of(), jdbc.queryForList("""
            SELECT concat_ws(' ', p.sku, p.current_stock, p.inventory_value, 'history:', sum(m.quantity), sum(m.value))
            FROM products p LEFT JOIN stock_movements m ON m.product_id = p.id AND m.company_id = p.company_id
            WHERE p.track_inventory
            GROUP BY p.id
            HAVING p.current_stock <> coalesce(sum(m.quantity), 0) + p.in_transit OR p.inventory_value <> coalesce(sum(m.value), 0)
                OR (p.current_stock = 0 AND p.inventory_value <> 0)""", String.class));
    }

    public static UUID addWarehouse(JdbcTemplate jdbc, long companyId, String code, String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouses (id, company_id, code, name) VALUES (?, ?, ?, ?)", id, companyId, code, name);
        return id;
    }

    /** Puts units of a product in another warehouse, in its total and in the history. They are worth nothing. */
    public static void enter(JdbcTemplate jdbc, UUID productId, UUID warehouseId, String quantity) {
        var units = new BigDecimal(quantity);
        jdbc.update("INSERT INTO stock_levels (company_id, product_id, warehouse_id, on_hand)"
            + " SELECT company_id, id, ?, ? FROM products WHERE id = ?", warehouseId, units, productId);
        jdbc.update("UPDATE products SET current_stock = current_stock + ? WHERE id = ?", units, productId);
        jdbc.update("INSERT INTO stock_movements (company_id, product_id, warehouse_id, kind, quantity, stock_after, value,"
            + " occurred_at, document_date) SELECT company_id, id, ?, 'OPENING', ?, current_stock, 0, now(), now()::date FROM products WHERE id = ?",
            warehouseId, units, productId);
    }

    public static BigDecimal onHand(JdbcTemplate jdbc, UUID productId, UUID warehouseId) {
        return jdbc.queryForObject("SELECT on_hand FROM stock_levels WHERE product_id = ? AND warehouse_id = ?",
            BigDecimal.class, productId, warehouseId);
    }
}
