package com.sanigest.billing.dtos.query;

import com.sanigest.billing.enums.filter.InvoiceListStatus;
import com.sanigest.billing.enums.sort.InvoiceSort;
import com.sanigest.billing.enums.type.PaymentCondition;

import java.time.LocalDate;

/** List filters. {@code text} already comes trimmed; it is not logged. */
public record InvoiceQuery(
    long companyId,
    int page,
    int size,
    String text,
    InvoiceListStatus status,
    PaymentCondition paymentCondition,
    LocalDate from,
    LocalDate to,
    InvoiceSort sort
) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;
    public static final int MAX_PAGE = 10_000;
    public static final int MAX_TEXT = 100;

    public InvoiceQuery {
        text = text == null ? "" : text;
        sort = sort == null ? InvoiceSort.ISSUE_DATE_DESC : sort;
    }

    @Override
    public String toString() {
        return "InvoiceQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", status=" + status
            + ", paymentCondition=" + paymentCondition + ", from=" + from + ", to=" + to + ", sort=" + sort + "]";
    }
}
