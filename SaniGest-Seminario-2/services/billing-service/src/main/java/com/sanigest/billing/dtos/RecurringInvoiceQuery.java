package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.RecurringInvoiceStatus;

/**
 * Filtros del listado; {@code text} no se registra.
 *
 * @param status {@code null} para todas
 */
public record RecurringInvoiceQuery(long companyId, int page, int size, String text, RecurringInvoiceStatus status) {

    @Override
    public String toString() {
        return "RecurringInvoiceQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", status=" + status
            + "]";
    }
}
