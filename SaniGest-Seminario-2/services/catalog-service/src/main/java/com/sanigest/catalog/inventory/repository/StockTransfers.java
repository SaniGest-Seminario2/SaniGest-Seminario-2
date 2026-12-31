package com.sanigest.catalog.inventory.repository;

import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.enums.ProductUnit;
import com.sanigest.catalog.inventory.dtos.SaveStockTransferCommand;
import com.sanigest.catalog.inventory.dtos.StockTransfer;
import com.sanigest.catalog.inventory.dtos.StockTransferAction;
import com.sanigest.catalog.inventory.dtos.StockTransferQuery;
import com.sanigest.catalog.inventory.enums.StockTransferStatus;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Transfers between warehouses. It only stores them: {@code StockTransferService} says what can be done, and moves the units. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class StockTransfers {

    private static final String SELECT = """
        SELECT t.*, a.number AS adjustment_number,
               (SELECT count(*) FROM stock_transfer_lines l WHERE l.transfer_id = t.id) AS line_count
        FROM stock_transfers t LEFT JOIN stock_adjustments a ON a.id = t.adjustment_id
        """;

    private final JdbcClient jdbc;

    public StockTransfers(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The transfer of an action already done. */
    public Optional<UUID> doneWith(long companyId, UUID idempotencyKey) {
        return jdbc.sql("SELECT transfer_id FROM stock_transfer_actions WHERE company_id = :companyId AND idempotency_key = :key")
            .param("companyId", companyId).param("key", idempotencyKey).query(UUID.class).optional();
    }

    public void done(StockTransferAction action, String what, UUID actorId, OffsetDateTime now) {
        jdbc.sql("""
                INSERT INTO stock_transfer_actions (company_id, idempotency_key, transfer_id, action, actor, created_at)
                VALUES (:companyId, :key, :id, :what, :actor, :now)
                """)
            .param("companyId", action.companyId()).param("key", action.idempotencyKey()).param("id", action.transferId())
            .param("what", what).param("actor", actorId).param("now", now).update();
    }

    public Optional<StockTransfer> find(long companyId, UUID id) {
        return jdbc.sql(SELECT + "WHERE t.company_id = :companyId AND t.id = :id")
            .param("companyId", companyId).param("id", id).query(StockTransfers::map).optional()
            .map(transfer -> transfer.withLines(lines(id)));
    }

    private List<StockTransfer.Line> lines(UUID id) {
        return jdbc.sql("""
                SELECT l.product_id, p.name, p.sku, p.unit, l.quantity, l.received, l.lot, l.serials,
                       l.received_serials
                FROM stock_transfer_lines l JOIN products p ON p.id = l.product_id
                WHERE l.transfer_id = :id ORDER BY l.position
                """)
            .param("id", id)
            .query((rs, row) -> new StockTransfer.Line(rs.getObject("product_id", UUID.class), rs.getString("name"),
                rs.getString("sku"), ProductUnit.valueOf(rs.getString("unit")), rs.getBigDecimal("quantity"),
                rs.getBigDecimal("received"), rs.getString("lot"), texts(rs, "serials"), texts(rs, "received_serials")))
            .list();
    }

    /** From most recent to oldest, without their lines. */
    public PageResult<StockTransfer> page(StockTransferQuery query) {
        String where = "WHERE t.company_id = :companyId AND (CAST(:status AS varchar) IS NULL OR t.status = :status)";
        String status = query.status() == null ? null : query.status().name();
        long total = jdbc.sql("SELECT count(*) FROM stock_transfers t " + where)
            .param("companyId", query.companyId()).param("status", status, Types.VARCHAR).query(Long.class).single();
        var items = jdbc.sql(SELECT + where + " ORDER BY t.created_at DESC, t.number DESC LIMIT :size OFFSET :offset")
            .param("companyId", query.companyId()).param("status", status, Types.VARCHAR)
            .param("size", query.size()).param("offset", (long) query.page() * query.size())
            .query(StockTransfers::map).list();
        return new PageResult<>(items, query.page(), query.size(), total, (int) ((total + query.size() - 1) / query.size()));
    }

    public void insert(UUID id, SaveStockTransferCommand values, UUID actorId, OffsetDateTime now) {
        jdbc.sql("""
                INSERT INTO stock_transfers (id, company_id, number, from_warehouse_id, to_warehouse_id, status, notes, created_by,
                                             created_at)
                VALUES (:id, :companyId, :number, :from, :to, 'DRAFT', :notes, :actor, :now)
                """)
            .param("id", id).param("companyId", values.companyId()).param("number", nextNumber(values.companyId()))
            .param("from", values.fromWarehouseId()).param("to", values.toWarehouseId())
            .param("notes", values.notes(), Types.VARCHAR).param("actor", actorId).param("now", now).update();
        insertLines(id, values.lines());
    }

    /** Replaces everything a draft says. */
    public void update(UUID id, SaveStockTransferCommand values) {
        jdbc.sql("""
                UPDATE stock_transfers SET from_warehouse_id = :from, to_warehouse_id = :to, notes = :notes, version = version + 1
                WHERE id = :id AND company_id = :companyId
                """)
            .param("id", id).param("companyId", values.companyId()).param("from", values.fromWarehouseId())
            .param("to", values.toWarehouseId()).param("notes", values.notes(), Types.VARCHAR).update();
        jdbc.sql("DELETE FROM stock_transfer_lines WHERE transfer_id = :id").param("id", id).update();
        insertLines(id, values.lines());
    }

    private void insertLines(UUID id, List<SaveStockTransferCommand.Line> lines) {
        for (int i = 0; i < lines.size(); i++) {
            jdbc.sql("""
                    INSERT INTO stock_transfer_lines (transfer_id, product_id, position, quantity, lot, serials)
                    VALUES (:id, :productId, :position, :quantity, :lot, :serials)
                    """)
                .param("id", id).param("productId", lines.get(i).productId()).param("position", i)
                .param("quantity", lines.get(i).quantity()).param("lot", lines.get(i).lot(), Types.VARCHAR)
                .param("serials", lines.get(i).serials().toArray(String[]::new), Types.ARRAY).update();
        }
    }

    public void sent(UUID id, UUID actorId, OffsetDateTime now) {
        jdbc.sql("UPDATE stock_transfers SET status = 'IN_TRANSIT', sent_by = :actor, sent_at = :now, version = version + 1 WHERE id = :id")
            .param("id", id).param("actor", actorId).param("now", now).update();
    }

    public void cancelled(UUID id) {
        jdbc.sql("UPDATE stock_transfers SET status = 'CANCELLED', version = version + 1 WHERE id = :id").param("id", id).update();
    }

    public void arrived(UUID id, UUID productId, BigDecimal quantity, List<String> serials) {
        jdbc.sql("""
                UPDATE stock_transfer_lines SET received = received + :quantity, received_serials = received_serials || :serials
                WHERE transfer_id = :id AND product_id = :productId
                """)
            .param("id", id).param("productId", productId).param("quantity", quantity)
            .param("serials", serials.toArray(String[]::new), Types.ARRAY).update();
    }

    /** After one or more {@link #arrived}: with nothing left to arrive, it is finished. */
    public void received(UUID id, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE stock_transfers t SET version = version + 1,
                    status = CASE WHEN p.pending THEN 'IN_TRANSIT' ELSE 'RECEIVED' END,
                    received_at = CASE WHEN p.pending THEN NULL ELSE CAST(:now AS timestamptz) END
                FROM (SELECT EXISTS (SELECT 1 FROM stock_transfer_lines WHERE transfer_id = :id AND received < quantity) AS pending) p
                WHERE t.id = :id
                """)
            .param("id", id).param("now", now).update();
    }

    /** Finished with something missing. */
    public void closed(UUID id, String reason, UUID adjustmentId, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE stock_transfers SET status = 'RECEIVED', received_at = :now, close_reason = :reason,
                                           adjustment_id = :adjustmentId, version = version + 1
                WHERE id = :id
                """)
            .param("id", id).param("reason", reason).param("adjustmentId", adjustmentId).param("now", now).update();
    }

    /** {@code TRA-000001}. If the transaction is rolled back, the number is not consumed. */
    private String nextNumber(long companyId) {
        long value = jdbc.sql("""
                INSERT INTO stock_transfer_sequences (company_id, last_value) VALUES (:companyId, 1)
                ON CONFLICT (company_id) DO UPDATE SET last_value = stock_transfer_sequences.last_value + 1
                RETURNING last_value
                """)
            .param("companyId", companyId).query(Long.class).single();
        return "TRA-" + String.format("%06d", value);
    }

    private static StockTransfer map(ResultSet rs, int row) throws SQLException {
        return new StockTransfer(rs.getObject("id", UUID.class), rs.getLong("company_id"), rs.getString("number"),
            rs.getObject("from_warehouse_id", UUID.class), rs.getObject("to_warehouse_id", UUID.class),
            StockTransferStatus.valueOf(rs.getString("status")), rs.getString("notes"), rs.getString("close_reason"),
            rs.getString("adjustment_number"), instant(rs, "created_at"), instant(rs, "sent_at"), instant(rs, "received_at"),
            rs.getLong("version"), rs.getInt("line_count"), List.of());
    }

    private static List<String> texts(ResultSet rs, String column) throws SQLException {
        return List.of((String[]) rs.getArray(column).getArray());
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
