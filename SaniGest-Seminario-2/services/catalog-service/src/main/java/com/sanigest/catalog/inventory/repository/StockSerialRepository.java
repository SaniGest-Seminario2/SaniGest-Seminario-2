package com.sanigest.catalog.inventory.repository;

import com.sanigest.catalog.inventory.dtos.query.StockSerialQuery;
import com.sanigest.catalog.inventory.dtos.view.LotQuantity;
import com.sanigest.catalog.inventory.dtos.view.StockEntry;
import com.sanigest.catalog.inventory.dtos.view.StockSerial;
import com.sanigest.catalog.inventory.dtos.view.StockSerial.Reference;
import com.sanigest.catalog.inventory.enums.status.SerialStatus;
import com.sanigest.catalog.inventory.enums.type.StockMovementKind;
import com.sanigest.catalog.utils.specification.ProductSpecifications;
import com.sanigest.paging.PageResult;
import com.sanigest.validation.utils.text.TextNormalizer;

import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What is known about each serial number ({@code stock_serials}). Its unit is in {@link StockLotRepository}, as a lot; this follows the
 * same movements, with the product locked ({@link StockLevelRepository#lock}).
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class StockSerialRepository {

    private final JdbcClient jdbc;

    public StockSerialRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean tracksSerials(UUID productId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM products WHERE id = :productId AND tracking = 'SERIAL')")
            .param("productId", productId).query(Boolean.class).single();
    }

    /** Whether the company has it now, in any warehouse or between two of them: it cannot enter again. */
    public boolean inStock(UUID productId, String serial) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM stock_serials
                               WHERE product_id = :productId AND serial = :serial AND status = 'IN_STOCK')
                """)
            .param("productId", productId).param("serial", serial).query(Boolean.class).single();
    }

    /**
     * Of some serial numbers, those that are in stock, with the warehouse they can leave from: empty if an invoice in progress set
     * them aside or if they are between two warehouses.
     */
    public Map<String, Optional<UUID>> findStocked(long companyId, UUID productId, Collection<String> serials,
        OffsetDateTime now) {
        if (serials.isEmpty()) return Map.of();
        return jdbc.sql("""
                SELECT s.serial, CASE WHEN EXISTS (
                        SELECT 1 FROM stock_reservation_lots l JOIN stock_reservations r USING (reservation_id, product_id)
                        WHERE l.product_id = s.product_id AND l.lot = s.serial AND r.expires_at > :now) THEN NULL ELSE s.warehouse_id END AS warehouse_id
                FROM stock_serials s
                WHERE s.company_id = :companyId AND s.product_id = :productId AND s.serial IN (:serials) AND s.status = 'IN_STOCK'
                ORDER BY s.serial
                """)
            .param("companyId", companyId).param("productId", productId).param("serials", serials).param("now", now)
            .query((resultSet, row) -> Map.entry(resultSet.getString("serial"),
                Optional.ofNullable(resultSet.getObject("warehouse_id", UUID.class)))).list()
            .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (first, same) -> first, LinkedHashMap::new));
    }

    /** Follows a movement whose lots, those of {@code entry}, already moved. The units without a serial are not recorded. */
    public void recordMovement(StockEntry entry, OffsetDateTime now) {
        for (var lot : entry.lots()) {
            if (lot.lot().equals(LotQuantity.NONE)) continue;
            if (entry.quantity().signum() > 0) recordEntry(entry, lot.lot(), now);
            else recordExit(entry, lot.lot(), now);
        }
    }

    /** Whoever had it no longer has it, nor its warranty. */
    private void recordEntry(StockEntry entry, String serial, OffsetDateTime now) {
        boolean purchase = entry.kind() == StockMovementKind.PURCHASE;
        jdbc.sql("""
                INSERT INTO stock_serials AS s (product_id, serial, company_id, status, warehouse_id, purchase_id, purchase_number, updated_at)
                VALUES (:productId, :serial, :companyId, 'IN_STOCK', :warehouseId, :purchaseId, :purchaseNumber, :now)
                ON CONFLICT (product_id, serial) DO UPDATE SET
                    status = 'IN_STOCK', warehouse_id = excluded.warehouse_id,
                    purchase_id = CASE WHEN :purchase THEN excluded.purchase_id ELSE s.purchase_id END,
                    purchase_number = CASE WHEN :purchase THEN excluded.purchase_number ELSE s.purchase_number END,
                    sale_id = NULL, sale_number = NULL, customer_id = NULL, warranty_until = NULL, updated_at = excluded.updated_at
                """)
            .param("productId", entry.productId()).param("serial", serial).param("companyId", entry.companyId())
            .param("warehouseId", entry.warehouseId()).param("purchase", purchase)
            .param("purchaseId", purchase ? entry.document().id() : null, Types.OTHER)
            .param("purchaseNumber", purchase ? entry.document().number() : null, Types.VARCHAR)
            .param("now", now).update();
    }

    private void recordExit(StockEntry entry, String serial, OffsetDateTime now) {
        var status = switch (entry.kind()) {
            case SALE -> SerialStatus.SOLD;
            case SUPPLIER_RETURN -> SerialStatus.RETURNED_TO_SUPPLIER;
            case TRANSFER_OUT -> SerialStatus.IN_STOCK;
            default -> SerialStatus.LOST;
        };
        boolean sold = status == SerialStatus.SOLD;
        jdbc.sql("""
                UPDATE stock_serials s SET status = :status, warehouse_id = NULL, sale_id = :saleId, sale_number = :saleNumber,
                    customer_id = :customerId, updated_at = :now,
                    warranty_until = (CAST(:soldOn AS date) + make_interval(months => p.warranty_months))::date
                FROM products p WHERE p.id = s.product_id AND s.product_id = :productId AND s.serial = :serial
                """)
            .param("status", status.name())
            .param("saleId", sold ? entry.document().id() : null, Types.OTHER)
            .param("saleNumber", sold ? entry.document().number() : null, Types.VARCHAR)
            .param("customerId", sold ? entry.document().customerId() : null, Types.OTHER)
            .param("soldOn", sold ? entry.documentDate() : null, Types.DATE)
            .param("now", now).param("productId", entry.productId()).param("serial", serial).update();
    }

    /** By product and serial. */
    public PageResult<StockSerial> findPage(StockSerialQuery query) {
        var where = new StringBuilder("FROM stock_serials s JOIN products p ON p.id = s.product_id WHERE s.company_id = :companyId");
        var params = new HashMap<String, Object>(Map.of("companyId", query.companyId()));
        if (query.warehouseId() != null) {
            where.append(" AND s.warehouse_id = :warehouseId");
            params.put("warehouseId", query.warehouseId());
        }
        if (query.productId() != null) {
            where.append(" AND s.product_id = :productId");
            params.put("productId", query.productId());
        }
        if (query.status() != null) {
            where.append(" AND s.status = :status");
            params.put("status", query.status().name());
        }
        String text = TextNormalizer.fold(query.text());
        if (!text.isEmpty()) {
            where.append(" AND (").append(Stream.of("s.serial", "p.name", "p.sku", "p.barcode")
                .map(column -> ProductSpecifications.foldedSql(column) + " LIKE :text ESCAPE '\\'")
                .collect(Collectors.joining(" OR "))).append(')');
            params.put("text", "%" + ProductSpecifications.escape(text) + "%");
        }
        long total = jdbc.sql("SELECT count(*) " + where).params(params).query(Long.class).single();
        var items = jdbc.sql("SELECT s.*, p.name, p.sku " + where + " ORDER BY lower(p.name), p.id, s.serial LIMIT :size OFFSET :offset")
            .params(params).param("size", query.size()).param("offset", (long) query.page() * query.size())
            .query((resultSet, row) -> new StockSerial(resultSet.getObject("product_id", UUID.class),
                resultSet.getString("name"), resultSet.getString("sku"),
                resultSet.getString("serial"), SerialStatus.valueOf(resultSet.getString("status")),
                resultSet.getObject("warehouse_id", UUID.class),
                Reference.of(resultSet.getObject("purchase_id", UUID.class), resultSet.getString("purchase_number")),
                Reference.of(resultSet.getObject("sale_id", UUID.class), resultSet.getString("sale_number")),
                resultSet.getObject("customer_id", UUID.class), resultSet.getObject("warranty_until", LocalDate.class)))
            .list();
        return new PageResult<>(items, query.page(), query.size(), total, (int) ((total + query.size() - 1) / query.size()));
    }
}
