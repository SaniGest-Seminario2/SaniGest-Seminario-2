package com.sanigest.catalog.inventory.dtos;

import com.sanigest.catalog.inventory.enums.StockMovementKind;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Units of a product that go in or out of a warehouse, to be recorded.
 *
 * @param quantity signed: what really moved. Zero only if {@code missing} says why
 * @param missing  what the document takes out and there was not; {@code null} if nothing is missing
 * @param cost     of all the units going in; {@code null}: at the average. Going out it does not apply
 */
public record StockEntry(long companyId, UUID productId, UUID warehouseId, StockMovementKind kind, BigDecimal quantity,
        BigDecimal missing, BigDecimal cost, Document document, LocalDate documentDate, Instant occurredAt) {

    /** @param partId credit note, reception or supplier note that moved the goods of the document, if it was not all of it */
    public record Document(UUID id, String number, UUID partId, String partNumber) {

        public static final Document NONE = new Document(null, null, null, null);
    }
}
