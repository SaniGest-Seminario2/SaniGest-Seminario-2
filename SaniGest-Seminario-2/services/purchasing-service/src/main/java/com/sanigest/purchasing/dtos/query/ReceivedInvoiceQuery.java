package com.sanigest.purchasing.dtos.query;

import com.sanigest.purchasing.enums.status.ReceivedInvoiceStatus;

/** Filters of the list; {@code status} {@code null} is all of them. {@code text} is not logged. */
public record ReceivedInvoiceQuery(long companyId, int page, int size, String text, ReceivedInvoiceStatus status) {

    @Override
    public String toString() {
        return "ReceivedInvoiceQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", status=" + status + "]";
    }
}
