package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.PaymentCondition;
import com.sanigest.billing.enums.PaymentStatus;
import com.sanigest.billing.enums.SaleSort;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Filters of the sales list (issued invoices). {@code from}/{@code to} are on the issue date, both inclusive;
 * {@code null} = no limit. {@code text} is not logged.
 */
public record SaleQuery(
    long companyId,
    int page,
    int size,
    String text,
    LocalDate from,
    LocalDate to,
    PaymentCondition paymentCondition,
    PaymentStatus paymentStatus,
    UUID customerId,
    SaleSort sort
) {

    public SaleQuery {
        text = text == null ? "" : text;
        sort = sort == null ? SaleSort.ISSUE_DATE_DESC : sort;
    }

    @Override
    public String toString() {
        return "SaleQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", from=" + from + ", to="
            + to + ", paymentCondition=" + paymentCondition + ", paymentStatus=" + paymentStatus + ", sort=" + sort + "]";
    }
}
