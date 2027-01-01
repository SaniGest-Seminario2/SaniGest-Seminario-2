package com.sanigest.catalog.inventory.repository;

import com.sanigest.catalog.enums.status.StockStatus;
import com.sanigest.catalog.enums.type.ProductTracking;
import com.sanigest.catalog.enums.type.ProductUnit;
import com.sanigest.catalog.inventory.StockSettings;
import com.sanigest.catalog.inventory.dtos.query.StockLevelQuery;
import com.sanigest.catalog.inventory.dtos.view.StockLevel;
import com.sanigest.catalog.inventory.utils.calculator.InventoryValue;
import com.sanigest.catalog.inventory.utils.time.BusinessDay;
import com.sanigest.catalog.utils.specification.ProductSpecifications;
import com.sanigest.paging.PageResult;
import com.sanigest.validation.utils.text.TextNormalizer;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Units of each product by warehouse ({@code stock_levels}). It is the only place that changes them, so that
 * {@code products.current_stock} is always their sum plus what is in transit between them ({@code products.in_transit}).
 * <p>
 * The product's row is the lock of all its warehouses. Whoever changes several products locks them in id order.
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class StockLevelRepository {

    private static final String SELECT = """
        SELECT p.id AS product_id, p.name, p.sku, p.unit, p.tracking, w.id AS warehouse_id, COALESCE(l.on_hand, 0) AS on_hand,
               l.min_stock, l.max_stock, l.location, COALESCE(l.version, 0) AS version,
               COALESCE((SELECT sum(r.quantity) FROM stock_reservations r
                         WHERE r.product_id = l.product_id AND r.warehouse_id = l.warehouse_id AND r.expires_at > :now), 0)
                   AS reserved,
        """ + StockLotRepository.EXPIRED + " AS expired ";

    /** {@code l} is empty if the product has never been in the warehouse. */
    private static final String FROM = """
        FROM products p JOIN warehouses w ON w.company_id = p.company_id
            LEFT JOIN stock_levels l ON l.product_id = p.id AND l.warehouse_id = w.id
        """;

    private final JdbcClient jdbc;

    public StockLevelRepository(JdbcClient jdbc) {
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
     * Leaves the warehouse with {@code onHand} units, and all of them worth what {@code total} says. Call it after
     * {@link #lock}. It raises the product's {@code version}: a simultaneous edit of the record fails instead of
     * overwriting the stock.
     */
    public void set(long companyId, UUID productId, UUID warehouseId, BigDecimal onHand, InventoryValue total,
            OffsetDateTime now) {
        saveOnHand(companyId, productId, warehouseId, onHand);
        jdbc.sql("""
                UPDATE products
                SET current_stock = (SELECT sum(on_hand) FROM stock_levels WHERE product_id = :productId) + in_transit,
                    inventory_value = :value, average_cost = :average, updated_at = :now, version = version + 1
                WHERE id = :productId AND company_id = :companyId
                """)
            .param("companyId", companyId).param("productId", productId).param("now", now)
            .param("value", total.value()).param("average", total.average()).update();
    }

    /**
     * Puts in the warehouse, or takes out of it, units that are still the company's: what leaves is in transit until it
     * arrives. As {@link #set}, after the lock and raising the version.
     */
    public void move(long companyId, UUID productId, UUID warehouseId, BigDecimal onHand, BigDecimal units, OffsetDateTime now) {
        saveOnHand(companyId, productId, warehouseId, onHand.add(units));
        jdbc.sql("""
                UPDATE products SET in_transit = in_transit - :units, updated_at = :now, version = version + 1
                WHERE id = :productId AND company_id = :companyId
                """)
            .param("companyId", companyId).param("productId", productId).param("units", units).param("now", now).update();
    }

    private void saveOnHand(long companyId, UUID productId, UUID warehouseId, BigDecimal onHand) {
        jdbc.sql("""
                INSERT INTO stock_levels (company_id, product_id, warehouse_id, on_hand)
                VALUES (:companyId, :productId, :warehouseId, :onHand)
                ON CONFLICT (product_id, warehouse_id)
                DO UPDATE SET on_hand = excluded.on_hand
                """)
            .param("companyId", companyId).param("productId", productId).param("warehouseId", warehouseId)
            .param("onHand", onHand).update();
    }

    public boolean tracksInventory(long companyId, UUID productId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM products WHERE id = :productId AND company_id = :companyId AND track_inventory)")
            .param("productId", productId).param("companyId", companyId).query(Boolean.class).single();
    }

    /** Units of the product in each warehouse that has or owes some, always in the same order. */
    public Map<UUID, BigDecimal> findUnitsByWarehouse(UUID productId) {
        var units = new LinkedHashMap<UUID, BigDecimal>();
        jdbc.sql("SELECT warehouse_id, on_hand FROM stock_levels WHERE product_id = :productId AND on_hand <> 0 ORDER BY warehouse_id")
            .param("productId", productId)
            .query(resultSet -> {
                units.put(resultSet.getObject("warehouse_id", UUID.class), resultSet.getBigDecimal("on_hand"));
            });
        return units;
    }

    /** Changes what the units are worth, not how many there are. As {@link #set}, after the lock and raising the version. */
    public void revalue(long companyId, UUID productId, InventoryValue total, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE products SET inventory_value = :value, average_cost = :average, updated_at = :now, version = version + 1
                WHERE id = :productId AND company_id = :companyId
                """)
            .param("companyId", companyId).param("productId", productId).param("now", now)
            .param("value", total.value()).param("average", total.average()).update();
    }

    /** Category that each product has now. Those without one are not there. */
    public Map<UUID, UUID> findCategories(long companyId, Collection<UUID> productIds) {
        var categories = new HashMap<UUID, UUID>();
        jdbc.sql("""
                SELECT id, category_id FROM products
                WHERE company_id = :companyId AND id IN (:productIds) AND category_id IS NOT NULL
                """)
            .param("companyId", companyId).param("productIds", productIds)
            .query((RowCallbackHandler) resultSet -> categories.put(
                resultSet.getObject("id", UUID.class), resultSet.getObject("category_id", UUID.class)));
        return categories;
    }

    /** What all the units of the product are worth. If it never had a cost, its average is that of the record. */
    public InventoryValue findInventoryValue(UUID productId) {
        return jdbc.sql("""
                SELECT current_stock, inventory_value, CASE WHEN average_cost > 0 THEN average_cost ELSE cost END AS average
                FROM products WHERE id = :productId
                """)
            .param("productId", productId)
            .query((resultSet, row) -> new InventoryValue(resultSet.getBigDecimal("current_stock"),
                resultSet.getBigDecimal("inventory_value"),
                resultSet.getBigDecimal("average"))).single();
    }

    /** Puts a product in the warehouse with {@code onHand} units; if it was already there, it does nothing. */
    public void enter(StockSettings settings, UUID warehouseId, BigDecimal onHand) {
        bindSettings(jdbc.sql("""
                INSERT INTO stock_levels (company_id, product_id, warehouse_id, on_hand, min_stock, max_stock, location)
                VALUES (:companyId, :productId, :warehouseId, :onHand, :min, :max, :location)
                ON CONFLICT (product_id, warehouse_id) DO NOTHING
                """), settings)
            .param("warehouseId", warehouseId).param("onHand", onHand).update();
    }

    /** Saves the limits and the location. Without changes, it does not raise the version. */
    public void save(StockSettings settings, UUID warehouseId) {
        bindSettings(jdbc.sql("""
                INSERT INTO stock_levels (company_id, product_id, warehouse_id, on_hand, min_stock, max_stock, location,
                                          version)
                VALUES (:companyId, :productId, :warehouseId, 0, :min, :max, :location, 1)
                ON CONFLICT (product_id, warehouse_id)
                DO UPDATE SET min_stock = excluded.min_stock, max_stock = excluded.max_stock,
                              location = excluded.location, version = stock_levels.version + 1
                WHERE (stock_levels.min_stock, stock_levels.max_stock, stock_levels.location)
                    IS DISTINCT FROM (excluded.min_stock, excluded.max_stock, excluded.location)
                """), settings)
            .param("warehouseId", warehouseId).update();
    }

    /** Leaves the product's record with the same limits and location. */
    public void copyToRecord(StockSettings settings, OffsetDateTime now) {
        bindSettings(jdbc.sql("""
                UPDATE products SET min_stock = :min, max_stock = :max, location = :location, updated_at = :now,
                                    version = version + 1
                WHERE id = :productId AND company_id = :companyId
                    AND (min_stock, max_stock, location) IS DISTINCT FROM (CAST(:min AS numeric), CAST(:max AS numeric), :location)
                """), settings).param("now", now).update();
    }

    private static JdbcClient.StatementSpec bindSettings(JdbcClient.StatementSpec sql, StockSettings settings) {
        return sql.param("companyId", settings.companyId()).param("productId", settings.productId())
            .param("min", settings.minStock(), java.sql.Types.NUMERIC)
            .param("max", settings.maxStock(), java.sql.Types.NUMERIC)
            .param("location", settings.location(), java.sql.Types.VARCHAR);
    }

    /** Version of the limits; 0 if the product has never been in the warehouse. */
    public long findVersion(UUID productId, UUID warehouseId) {
        return jdbc.sql("SELECT version FROM stock_levels WHERE product_id = :productId AND warehouse_id = :warehouseId")
            .param("productId", productId).param("warehouseId", warehouseId)
            .query(Long.class).optional().orElse(0L);
    }

    public Optional<StockLevel> find(long companyId, UUID productId, UUID warehouseId, OffsetDateTime now) {
        return jdbc.sql(SELECT + FROM + "WHERE l.company_id = :companyId AND l.product_id = :productId AND l.warehouse_id = :warehouseId")
            .param("companyId", companyId).param("productId", productId).param("warehouseId", warehouseId)
            .param("now", now).param("today", BusinessDay.of(now.toInstant())).query(StockLevelRepository::map)
            .optional();
    }

    /** By product name; the same product, by warehouse code. */
    public PageResult<StockLevel> findPage(StockLevelQuery query, OffsetDateTime now) {
        var where = new StringBuilder("WHERE p.company_id = :companyId AND ")
            .append(query.allProducts() ? "p.track_inventory AND (w.active OR l.product_id IS NOT NULL)" : "l.product_id IS NOT NULL");
        var params = new HashMap<String, Object>(Map.of("companyId", query.companyId()));
        if (query.warehouseId() != null) {
            where.append(" AND w.id = :warehouseId");
            params.put("warehouseId", query.warehouseId());
        }
        if (query.productId() != null) {
            where.append(" AND p.id = :productId");
            params.put("productId", query.productId());
        }
        String text = TextNormalizer.fold(query.text());
        if (!text.isEmpty()) {
            where.append(" AND (").append(Stream.of("p.name", "p.sku", "p.barcode")
                .map(column -> ProductSpecifications.foldedSql(column) + " LIKE :text ESCAPE '\\'")
                .collect(Collectors.joining(" OR "))).append(')');
            params.put("text", "%" + ProductSpecifications.escape(text) + "%");
        }
        if (query.status() != null) {
            where.append(" AND ").append(sqlCondition(query.status()));
        }
        long total = jdbc.sql("SELECT count(*) " + FROM + where)
            .params(params).query(Long.class).single();
        var items = jdbc.sql(SELECT + FROM + where + " ORDER BY lower(p.name), p.id, lower(w.code) LIMIT :size OFFSET :offset")
            .params(params).param("now", now).param("today", BusinessDay.of(now.toInstant())).param("size", query.size())
            .param("offset", (long) query.page() * query.size()).query(StockLevelRepository::map).list();
        return new PageResult<>(items, query.page(), query.size(), total,
            (int) ((total + query.size() - 1) / query.size()));
    }

    /** Same rule as {@link StockStatus#of}. */
    private static String sqlCondition(StockStatus status) {
        return switch (status) {
            case OUT_OF_STOCK -> "COALESCE(l.on_hand, 0) <= 0";
            case LOW -> "l.on_hand > 0 AND l.on_hand < COALESCE(l.min_stock, 0)";
            case AT_MINIMUM -> "l.on_hand > 0 AND l.on_hand = COALESCE(l.min_stock, 0)";
            case AVAILABLE -> "l.on_hand > COALESCE(l.min_stock, 0)";
        };
    }

    private static StockLevel map(ResultSet resultSet, int row) throws SQLException {
        return new StockLevel(resultSet.getObject("product_id", UUID.class), resultSet.getString("name"),
            resultSet.getString("sku"),
            ProductUnit.valueOf(resultSet.getString("unit")), ProductTracking.valueOf(resultSet.getString("tracking")),
            resultSet.getObject("warehouse_id", UUID.class),
            resultSet.getBigDecimal("on_hand"), resultSet.getBigDecimal("reserved"), resultSet.getBigDecimal("expired"),
            resultSet.getBigDecimal("min_stock"),
            resultSet.getBigDecimal("max_stock"), resultSet.getString("location"), resultSet.getLong("version"));
    }

    /** Also if the warehouses add up to zero, because one can owe what another has, and if everything is in transit. */
    public boolean hasUnits(UUID productId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM stock_levels WHERE product_id = :productId AND on_hand <> 0)
                    OR EXISTS (SELECT 1 FROM products WHERE id = :productId AND in_transit <> 0)
                """)
            .param("productId", productId).query(Boolean.class).single();
    }

    public void delete(long companyId, UUID productId) {
        jdbc.sql("DELETE FROM stock_levels WHERE product_id = :productId AND company_id = :companyId")
            .param("productId", productId).param("companyId", companyId).update();
    }
}
