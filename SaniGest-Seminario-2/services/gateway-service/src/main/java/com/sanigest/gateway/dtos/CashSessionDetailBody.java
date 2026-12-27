package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/** Ficha del turno: sus campos más los cobros, las ventas de contado y las devoluciones en efectivo, del más reciente al más antiguo. */
public record CashSessionDetailBody(String id, String number, String cashierId, String openedBy, Instant openedAt,
        Instant expiresAt, boolean expired, String openingFloat, String status, long version, CashSessionTotalsBody totals, String countedCash,
        String difference, Instant closedAt, String closedBy, String notes, List<CashCollectionBody> collections,
        List<Document> sales, List<Document> refunds) {

    /** {@code number}: factura, o nota de crédito sobre {@code invoiceId}. */
    public record Document(String invoiceId, String number, String customerName, String amount) {}
}
