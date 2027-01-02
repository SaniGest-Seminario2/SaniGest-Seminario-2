package com.sanigest.billing.dtos.query;

import com.sanigest.billing.enums.status.RecurringInvoiceStatus;

/**
 * List filters; {@code text} is not logged.
 *
 * @param status {@code null} for all
 */
public record RecurringInvoiceQuery(long companyId, int page, int size, String text, RecurringInvoiceStatus status) {

    @Override
    public String toString() {
        return "RecurringInvoiceQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", status=" + status
            + "]";
    }
}
