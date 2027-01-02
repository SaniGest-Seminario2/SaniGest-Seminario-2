package com.sanigest.customer.dtos.query;

import com.sanigest.customer.enums.sort.CustomerSort;
import com.sanigest.customer.enums.status.CustomerStatus;

/**
 * List filters. {@code text} already comes without leading or trailing spaces; it may be a document or a phone
 * number, so {@code toString()} does not include it.
 */
public record CustomerQuery(long companyId, int page, int size, String text, CustomerStatus status,
        CustomerSort sort) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;
    public static final int MAX_PAGE = 10_000;
    public static final int MAX_TEXT = 100;

    public CustomerQuery {
        text = text == null ? "" : text;
        sort = sort == null ? CustomerSort.NAME_ASC : sort;
    }

    @Override
    public String toString() {
        return "CustomerQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", status=" + status
            + ", sort=" + sort + "]";
    }
}
