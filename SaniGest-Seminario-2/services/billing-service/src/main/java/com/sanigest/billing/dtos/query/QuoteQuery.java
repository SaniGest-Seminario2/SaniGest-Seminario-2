package com.sanigest.billing.dtos.query;

import com.sanigest.billing.enums.status.QuoteStatus;

import java.time.LocalDate;

/**
 * List filters; {@code text} is not logged.
 *
 * @param status {@code null} for all
 * @param today  separates the open ones from the expired ones
 */
public record QuoteQuery(long companyId, int page, int size, String text, QuoteStatus status, LocalDate today) {

    @Override
    public String toString() {
        return "QuoteQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", status=" + status + "]";
    }
}
