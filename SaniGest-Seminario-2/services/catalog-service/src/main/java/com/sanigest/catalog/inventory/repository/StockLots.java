package com.sanigest.catalog.inventory.repository;

import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.enums.ProductUnit;
import com.sanigest.catalog.inventory.dtos.LotQuantity;
import com.sanigest.catalog.inventory.dtos.LotStock;
import com.sanigest.catalog.inventory.dtos.MovedLot;
import com.sanigest.catalog.inventory.dtos.StockLot;
import com.sanigest.catalog.inventory.dtos.StockLotQuery;
import com.sanigest.catalog.inventory.policy.BusinessDay;
import com.sanigest.catalog.repository.ProductSpecifications;
import com.sanigest.catalog.utils.Texts;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Units of each lot by warehouse ({@code stock_lots}), only of the products controlled by lot or by serial number. They change together with the
 * stock of the warehouse, with the product locked ({@link StockLevels#lock}), and always add up to it.
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class StockLots {

    /** Units of a lot set aside by the invoices in progress. */
    private static final String RESERVED = """
        COALESCE((SELECT sum(rl.quantity) FROM stock_reservation_lots rl JOIN stock_reservations r USING (reservation_id, product_id)
                  WHERE rl.product_id = s.product_id AND rl.lot = s.lot AND r.warehouse_id = s.warehouse_id
                      AND r.expires_at > :now), 0)
        """;

    /** Units of {@code l}, a row of {@code stock_levels}, that expired before {@code :today} and nobody set aside. */
    static final String EXPIRED = """
        COALESCE((SELECT sum(greatest(s.on_hand - %s, 0))
                  FROM stock_lots s JOIN product_lots d ON d.product_id = s.product_id AND d.lot = s.lot
                  WHERE s.product_id = l.product_id AND s.warehouse_id = l.warehouse_id AND d.expires_on < :today), 0)
        """.formatted(RESERVED);

    private static final String FROM = """
        FROM stock_lots s JOIN product_lots d ON d.product_id = s.product_id AND d.lot = s.lot
            JOIN products p ON p.id = s.product_id
        """;

    private final JdbcClient jdbc;

    public StockLots(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Also by serial number: each one is a lot of a single unit. */
    public boolean tracks(UUID productId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM products WHERE id = :productId AND tracking <> 'NONE')")
            .param("productId", productId).query(Boolean.class).single();
    }

    /** Those with units in the warehouse: by expiry date, and at the end those that do not expire. */
    public List<LotStock> in(UUID productId, UUID warehouseId, OffsetDateTime now) {
        return jdbc.sql("SELECT s.lot, d.expires_on, s.on_hand, " + RESERVED + " AS reserved " + FROM + """
                WHERE s.product_id = :productId AND s.warehouse_id = :warehouseId AND s.on_hand > 0
                ORDER BY d.expires_on NULLS LAST, s.lot
                """)
            .param("productId", productId).param("warehouseId", warehouseId).param("now", now)
            .query((rs, row) -> stock(rs)).list();
    }

    /** Units of a lot, also if the product has never had it. */
    public BigDecimal onHand(UUID productId, UUID warehouseId, String lot) {
        return jdbc.sql("SELECT on_hand FROM stock_lots WHERE product_id = :productId AND warehouse_id = :warehouseId AND lot = :lot")
            .param("productId", productId).param("warehouseId", warehouseId).param("lot", lot)
            .query(BigDecimal.class).optional().orElse(BigDecimal.ZERO);
    }

    /** @return {@code null} if it does not expire or the product has never had it */
    public LocalDate expiryOf(UUID productId, String lot) {
        return jdbc.sql("SELECT expires_on FROM product_lots WHERE product_id = :productId AND lot = :lot AND expires_on IS NOT NULL")
            .param("productId", productId).param("lot", lot).query(LocalDate.class).optional().orElse(null);
    }

    /** Records the lot. Its date, if there is one, replaces the previous one in every warehouse; {@code null} keeps it. */
    public void define(UUID productId, String lot, LocalDate expiresOn) {
        jdbc.sql("""
                INSERT INTO product_lots (product_id, lot, expires_on) VALUES (:productId, :lot, :expiresOn)
                ON CONFLICT (product_id, lot) DO UPDATE SET expires_on = excluded.expires_on WHERE excluded.expires_on IS NOT NULL
                """)
            .param("productId", productId).param("lot", lot).param("expiresOn", expiresOn, Types.DATE).update();
    }

    /**
     * Moves the units of a movement already in the history. After changing the stock of the warehouse.
     *
     * @param sign 1 if they go in, -1 if they go out
     */
    public void move(long movementId, UUID productId, UUID warehouseId, List<LotQuantity> lots, int sign) {
        for (var lot : lots) {
            BigDecimal units = sign < 0 ? lot.quantity().negate() : lot.quantity();
            define(productId, lot.lot(), null);
            // Not an upsert: its check would see the units that go out as a new row below zero.
            int updated = jdbc.sql("""
                    UPDATE stock_lots SET on_hand = on_hand + :units
                    WHERE product_id = :productId AND warehouse_id = :warehouseId AND lot = :lot
                    """)
                .param("units", units).param("productId", productId).param("warehouseId", warehouseId).param("lot", lot.lot()).update();
            if (updated == 0) {
                jdbc.sql("INSERT INTO stock_lots (product_id, warehouse_id, lot, on_hand) VALUES (:productId, :warehouseId, :lot, :units)")
                    .param("units", units).param("productId", productId).param("warehouseId", warehouseId).param("lot", lot.lot()).update();
            }
            jdbc.sql("INSERT INTO stock_movement_lots (movement_id, lot, quantity) VALUES (:movementId, :lot, :units)")
                .param("movementId", movementId).param("lot", lot.lot()).param("units", units).update();
        }
    }

    /**
     * What a document has left in each lot, with all its movements: negative, what it took and has not come back; positive, what it
     * brought and has not gone back. By expiry date.
     */
    public List<LotQuantity> net(UUID productId, UUID documentId) {
        return jdbc.sql("""
                SELECT ml.lot, sum(ml.quantity) AS quantity
                FROM stock_movements m JOIN stock_movement_lots ml ON ml.movement_id = m.id
                    JOIN product_lots d ON d.product_id = m.product_id AND d.lot = ml.lot
                WHERE m.product_id = :productId AND m.document_id = :documentId
                GROUP BY ml.lot, d.expires_on HAVING sum(ml.quantity) <> 0
                ORDER BY d.expires_on NULLS LAST, ml.lot
                """)
            .param("productId", productId).param("documentId", documentId)
            .query((rs, row) -> quantity(rs)).list();
    }

    public void reserve(UUID reservationId, UUID productId, List<LotQuantity> lots) {
        lots.forEach(lot -> jdbc.sql("""
                INSERT INTO stock_reservation_lots (reservation_id, product_id, lot, quantity)
                VALUES (:reservationId, :productId, :lot, :quantity)
                """)
            .param("reservationId", reservationId).param("productId", productId).param("lot", lot.lot())
            .param("quantity", lot.quantity()).update());
    }

    public List<LotQuantity> reservedBy(UUID reservationId, UUID productId) {
        return jdbc.sql("""
                SELECT lot, quantity FROM stock_reservation_lots
                WHERE reservation_id = :reservationId AND product_id = :productId ORDER BY lot
                """)
            .param("reservationId", reservationId).param("productId", productId).query((rs, row) -> quantity(rs)).list();
    }

    /** The lots of each movement of the history that has some. */
    public Map<Long, List<MovedLot>> ofMovements(Collection<Long> movementIds) {
        if (movementIds.isEmpty()) return Map.of();
        var lots = new HashMap<Long, List<MovedLot>>();
        jdbc.sql("""
                SELECT ml.movement_id, ml.lot, d.expires_on, ml.quantity
                FROM stock_movement_lots ml JOIN stock_movements m ON m.id = ml.movement_id
                    JOIN product_lots d ON d.product_id = m.product_id AND d.lot = ml.lot
                WHERE ml.movement_id IN (:ids) ORDER BY d.expires_on NULLS LAST, ml.lot
                """)
            .param("ids", movementIds)
            .query(rs -> {
                lots.computeIfAbsent(rs.getLong("movement_id"), id -> new ArrayList<>())
                    .add(new MovedLot(rs.getString("lot"), rs.getObject("expires_on", LocalDate.class), rs.getBigDecimal("quantity")));
            });
        return lots;
    }

    /** Those with units, by expiry date. */
    public PageResult<StockLot> page(StockLotQuery query, OffsetDateTime now) {
        var where = new StringBuilder("WHERE p.company_id = :companyId AND p.tracking = 'LOT' AND s.on_hand > 0");
        var params = new HashMap<String, Object>(Map.of("companyId", query.companyId()));
        if (query.warehouseId() != null) {
            where.append(" AND s.warehouse_id = :warehouseId");
            params.put("warehouseId", query.warehouseId());
        }
        if (query.productId() != null) {
            where.append(" AND s.product_id = :productId");
            params.put("productId", query.productId());
        }
        if (query.expiresUntil() != null) {
            where.append(" AND d.expires_on <= :expiresUntil");
            params.put("expiresUntil", query.expiresUntil());
        }
        String text = Texts.fold(query.text());
        if (!text.isEmpty()) {
            where.append(" AND (").append(Stream.of("s.lot", "p.name", "p.sku", "p.barcode")
                .map(column -> ProductSpecifications.foldedSql(column) + " LIKE :text ESCAPE '\\'")
                .collect(Collectors.joining(" OR "))).append(')');
            params.put("text", "%" + ProductSpecifications.escape(text) + "%");
        }
        LocalDate today = BusinessDay.of(now.toInstant());
        long total = jdbc.sql("SELECT count(*) " + FROM + where).params(params).query(Long.class).single();
        var items = jdbc.sql("SELECT s.product_id, p.name, p.sku, p.unit, s.warehouse_id, s.lot, d.expires_on, s.on_hand, " + RESERVED
                + " AS reserved " + FROM + where
                + " ORDER BY d.expires_on NULLS LAST, lower(p.name), p.id, s.lot, s.warehouse_id LIMIT :size OFFSET :offset")
            .params(params).param("now", now).param("size", query.size()).param("offset", (long) query.page() * query.size())
            .query((rs, row) -> StockLot.of(rs.getObject("product_id", UUID.class), rs.getString("name"), rs.getString("sku"),
                ProductUnit.valueOf(rs.getString("unit")), rs.getObject("warehouse_id", UUID.class), stock(rs), today))
            .list();
        return new PageResult<>(items, query.page(), query.size(), total, (int) ((total + query.size() - 1) / query.size()));
    }

    private static LotStock stock(ResultSet rs) throws SQLException {
        return new LotStock(rs.getString("lot"), rs.getObject("expires_on", LocalDate.class), rs.getBigDecimal("on_hand"),
            rs.getBigDecimal("reserved"));
    }

    private static LotQuantity quantity(ResultSet rs) throws SQLException {
        return new LotQuantity(rs.getString("lot"), rs.getBigDecimal("quantity"));
    }
}
