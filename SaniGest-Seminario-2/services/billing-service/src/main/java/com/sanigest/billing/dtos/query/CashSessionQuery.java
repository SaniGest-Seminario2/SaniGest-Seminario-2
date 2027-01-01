package com.sanigest.billing.dtos.query;

import com.sanigest.billing.enums.status.CashSessionStatus;

import java.time.LocalDate;
import java.util.UUID;

/** Filters of the shift history. {@code from}/{@code to} on the opening date in America/Santo_Domingo. */
public record CashSessionQuery(long companyId, int page, int size, CashSessionStatus status, LocalDate from,
        LocalDate to, UUID cashierId) {

    /** The same filter, limited to one cashier (without {@code CASH_SESSIONS_READ}). */
    public CashSessionQuery onlyCashier(UUID cashier) {
        return new CashSessionQuery(companyId, page, size, status, from, to, cashier);
    }
}
