package com.sanigest.catalog.inventory.repository;

import com.sanigest.catalog.inventory.StockSettings;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Units of each product by warehouse ({@code stock_levels}). It is the only place that changes them, so that
 * {@code products.current_stock} is always their sum.
 * <p>
 * The product's row is the lock of all its warehouses. Whoever changes several products locks them in id order.
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class StockLevels {

    private final JdbcClient jdbc;

    public StockLevels(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Locks the product until the end of the transaction.
     *
     * @return its units in the warehouse; empty if it does not track stock or is not the company's
     */
    public Optional<BigDecimal> lock(long companyId, UUID productId, UUID warehouseId) {
        boolean tracked = jdbc.sql("""
                SELECT id FROM products WHERE id = :productId AND company_id = :companyId AND track_inventory FOR UPDATE
                """)
            .param("productId", productId).param("companyId", companyId)
            .query(UUID.class).optional().isPresent();
        if (!tracked) {
            return Optional.empty();
        }
        // A separate query, after the lock: it sees what whoever had the product locked left behind.
        return Optional.of(jdbc.sql("""
                SELECT on_hand FROM stock_levels
                WHERE product_id = :productId AND warehouse_id = :warehouseId AND company_id = :companyId
                """)
            .param("productId", productId).param("warehouseId", warehouseId).param("companyId", companyId)
            .query(BigDecimal.class).optional().orElse(BigDecimal.ZERO));
    }

    /**
     * Leaves the warehouse with {@code onHand} units. Call it after {@link #lock}. It raises the product's
     * {@code version}: a simultaneous edit of the record fails instead of overwriting the stock.
     *
     * @return the product's total, the sum of all its warehouses
     */
    public BigDecimal set(long companyId, UUID productId, UUID warehouseId, BigDecimal onHand, OffsetDateTime now) {
        jdbc.sql("""
                INSERT INTO stock_levels (company_id, product_id, warehouse_id, on_hand)
                VALUES (:companyId, :productId, :warehouseId, :onHand)
                ON CONFLICT (product_id, warehouse_id)
                DO UPDATE SET on_hand = excluded.on_hand, version = stock_levels.version + 1
                """)
            .param("companyId", companyId).param("productId", productId).param("warehouseId", warehouseId)
            .param("onHand", onHand).update();
        return jdbc.sql("""
                UPDATE products
                SET current_stock = (SELECT sum(on_hand) FROM stock_levels WHERE product_id = :productId),
                    updated_at = :now, version = version + 1
                WHERE id = :productId AND company_id = :companyId
                RETURNING current_stock
                """)
            .param("companyId", companyId).param("productId", productId).param("now", now)
            .query(BigDecimal.class).single();
    }

    /** Saves the limits and the location. A product new to the warehouse enters with {@code initial} units. */
    public void save(StockSettings settings, UUID warehouseId, BigDecimal initial) {
        jdbc.sql("""
                INSERT INTO stock_levels (company_id, product_id, warehouse_id, on_hand, min_stock, max_stock, location)
                VALUES (:companyId, :productId, :warehouseId, :initial, :min, :max, :location)
                ON CONFLICT (product_id, warehouse_id)
                DO UPDATE SET min_stock = excluded.min_stock, max_stock = excluded.max_stock,
                              location = excluded.location, version = stock_levels.version + 1
                WHERE (stock_levels.min_stock, stock_levels.max_stock, stock_levels.location)
                    IS DISTINCT FROM (excluded.min_stock, excluded.max_stock, excluded.location)
                """)
            .param("companyId", settings.companyId()).param("productId", settings.productId())
            .param("warehouseId", warehouseId).param("initial", initial)
            .param("min", settings.minStock(), java.sql.Types.NUMERIC)
            .param("max", settings.maxStock(), java.sql.Types.NUMERIC)
            .param("location", settings.location(), java.sql.Types.VARCHAR)
            .update();
    }

    public void delete(long companyId, UUID productId) {
        jdbc.sql("DELETE FROM stock_levels WHERE product_id = :productId AND company_id = :companyId")
            .param("productId", productId).param("companyId", companyId).update();
    }
}
