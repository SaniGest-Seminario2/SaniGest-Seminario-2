package com.sanigest.catalog.inventory.repository;

import com.sanigest.catalog.inventory.dtos.query.KardexQuery;
import com.sanigest.catalog.inventory.dtos.view.Kardex;
import com.sanigest.catalog.inventory.dtos.view.StockEntry;
import com.sanigest.catalog.inventory.enums.type.StockMovementKind;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The history by business date, with its balances. A document that arrives late goes in its date, so the balances are
 * added up here: those stored are in order of arrival.
 */
@Repository
public class KardexRepository {

    private static final LocalDate BEGINNING = LocalDate.of(1, 1, 1);
    private static final LocalDate END = LocalDate.of(9999, 12, 31);

    private static final String MOVEMENTS = """
        FROM stock_movements m
        WHERE m.company_id = :companyId AND m.product_id = :productId
            AND (CAST(:warehouseId AS uuid) IS NULL OR m.warehouse_id = :warehouseId)
        """;
    /** Between warehouses the company neither gains nor loses units. */
    private static final String UNITS = "CASE WHEN CAST(:warehouseId AS uuid) IS NULL AND kind IN ('TRANSFER_OUT', 'TRANSFER_IN')"
        + " THEN 0 ELSE quantity END";
    private static final String LISTED = "document_date BETWEEN :from AND :to AND (CAST(:kind AS varchar) IS NULL OR kind = :kind)";

    /** @param listed rows of the filter */
    public record Totals(long listed, Kardex.Balance opening, Kardex.Balance closing) {}

    private final JdbcClient jdbc;

    public KardexRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Totals calculateTotals(KardexQuery query) {
        return filter(jdbc.sql("SELECT count(*) FILTER (WHERE " + LISTED + ") AS listed,"
                + " COALESCE(sum(" + UNITS + ") FILTER (WHERE document_date < :from), 0) AS opening,"
                + " COALESCE(sum(value) FILTER (WHERE document_date < :from), 0.00) AS opening_value,"
                + " COALESCE(sum(" + UNITS + ") FILTER (WHERE document_date <= :to), 0) AS closing,"
                + " COALESCE(sum(value) FILTER (WHERE document_date <= :to), 0.00) AS closing_value " + MOVEMENTS), query)
            .query((resultSet, row) -> new Totals(resultSet.getLong("listed"),
                readBalance(query, resultSet, "opening", "opening_value"),
                readBalance(query, resultSet, "closing", "closing_value")))
            .single();
    }

    public List<Kardex.Entry> findEntries(KardexQuery query, int limit, long offset) {
        return filter(jdbc.sql("WITH movements AS (SELECT m.*, sum(" + UNITS + ") OVER earlier AS balance,"
                + " COALESCE(sum(value) OVER earlier, 0.00) AS balance_value " + MOVEMENTS
                + " WINDOW earlier AS (ORDER BY document_date, id)),"
                + " listed AS (SELECT * FROM movements WHERE " + LISTED + " ORDER BY document_date, id LIMIT :limit OFFSET :offset)"
                + """
                 SELECT l.*, w.code, COALESCE(a.notes, r.reason) AS notes
                FROM listed l JOIN warehouses w ON w.id = l.warehouse_id
                    LEFT JOIN stock_adjustments a ON l.kind = 'ADJUSTMENT' AND a.id = l.document_id
                    LEFT JOIN stock_revaluations r ON l.kind = 'REVALUATION' AND r.id = l.document_id
                ORDER BY l.document_date, l.id
                """), query)
            .param("limit", limit).param("offset", offset)
            .query((resultSet, row) -> new Kardex.Entry(resultSet.getLong("id"),
                resultSet.getObject("document_date", LocalDate.class),
                StockMovementKind.valueOf(resultSet.getString("kind")),
                new StockEntry.Document(resultSet.getObject("document_id", UUID.class),
                    resultSet.getString("document_number"),
                    resultSet.getObject("part_id", UUID.class), resultSet.getString("part_number")),
                resultSet.getObject("warehouse_id", UUID.class), resultSet.getString("code"),
                resultSet.getBigDecimal("quantity"),
                resultSet.getBigDecimal("missing"), resultSet.getBigDecimal("unit_cost"),
                resultSet.getBigDecimal("value"),
                zeroToNull(resultSet.getBigDecimal("cost_difference")),
                readBalance(query, resultSet, "balance", "balance_value"),
                resultSet.getString("notes")))
            .list();
    }

    private static Kardex.Balance readBalance(KardexQuery query, ResultSet resultSet, String quantity,
        String value) throws SQLException {
        return new Kardex.Balance(resultSet.getBigDecimal(quantity),
            query.warehouseId() == null ? resultSet.getBigDecimal(value) : null);
    }

    private static BigDecimal zeroToNull(BigDecimal amount) {
        return amount == null || amount.signum() == 0 ? null : amount;
    }

    private static JdbcClient.StatementSpec filter(JdbcClient.StatementSpec sql, KardexQuery query) {
        return sql.param("companyId", query.companyId()).param("productId", query.productId())
            .param("warehouseId", query.warehouseId(), java.sql.Types.OTHER)
            .param("from", query.from() == null ? BEGINNING : query.from())
            .param("to", query.to() == null ? END : query.to())
            .param("kind", query.kind() == null ? null : query.kind().name(), java.sql.Types.VARCHAR);
    }
}
