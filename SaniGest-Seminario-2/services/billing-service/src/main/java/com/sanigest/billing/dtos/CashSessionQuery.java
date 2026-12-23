package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.CashSessionStatus;

import java.time.LocalDate;
import java.util.UUID;

/** Filtros del historial de turnos. {@code from}/{@code to} sobre la fecha de apertura en America/Santo_Domingo. */
public record CashSessionQuery(long companyId, int page, int size, CashSessionStatus status, LocalDate from,
        LocalDate to, UUID cashierId) {

    /** El mismo filtro, limitado a un cajero (sin {@code CASH_SESSIONS_READ}). */
    public CashSessionQuery onlyCashier(UUID cashier) {
        return new CashSessionQuery(companyId, page, size, status, from, to, cashier);
    }
}
