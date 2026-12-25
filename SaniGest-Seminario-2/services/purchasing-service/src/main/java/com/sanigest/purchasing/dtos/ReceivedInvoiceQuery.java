package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.ReceivedInvoiceStatus;

/** Filtros del listado; {@code status} {@code null} son todas. {@code text} no se registra. */
public record ReceivedInvoiceQuery(long companyId, int page, int size, String text, ReceivedInvoiceStatus status) {

    @Override
    public String toString() {
        return "ReceivedInvoiceQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", status=" + status + "]";
    }
}
