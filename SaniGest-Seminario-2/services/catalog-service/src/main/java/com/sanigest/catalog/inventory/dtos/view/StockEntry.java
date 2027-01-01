package com.sanigest.catalog.inventory.dtos.view;

import com.sanigest.catalog.inventory.enums.type.StockMovementKind;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Units of a product that go in or out of a warehouse, to be recorded.
 *
 * @param quantity signed: what really moved. Zero only if {@code missing} says why
 * @param missing  what the document takes out and there was not; {@code null} if nothing is missing
 * @param cost     of all the units going in; {@code null}: at the average. Going out it does not apply
 * @param lots     which ones to move, in order, if the product is controlled by lot. Without them, or if they do not reach, those
 *                 that the ledger chooses. Once recorded, those that moved
 */
public record StockEntry(long companyId, UUID productId, UUID warehouseId, StockMovementKind kind, BigDecimal quantity,
        BigDecimal missing, BigDecimal cost, Document document, LocalDate documentDate, Instant occurredAt,
        List<LotQuantity> lots) {

    public StockEntry(long companyId, UUID productId, UUID warehouseId, StockMovementKind kind, BigDecimal quantity,
            BigDecimal missing, BigDecimal cost, Document document, LocalDate documentDate, Instant occurredAt) {
        this(companyId, productId, warehouseId, kind, quantity, missing, cost, document, documentDate, occurredAt, List.of());
    }

    public StockEntry withLots(List<LotQuantity> chosen) {
        return new StockEntry(companyId, productId, warehouseId, kind, quantity, missing, cost, document, documentDate, occurredAt,
            List.copyOf(chosen));
    }

    /**
     * @param partId     credit note, reception or supplier note that moved the goods of the document, if it was not all of it
     * @param customerId of the invoice; {@code null} in what is not one
     */
    public record Document(UUID id, String number, UUID partId, String partNumber, UUID customerId) {

        public Document(UUID id, String number, UUID partId, String partNumber) {
            this(id, number, partId, partNumber, null);
        }

        public static final Document NONE = new Document(null, null, null, null);
    }
}
