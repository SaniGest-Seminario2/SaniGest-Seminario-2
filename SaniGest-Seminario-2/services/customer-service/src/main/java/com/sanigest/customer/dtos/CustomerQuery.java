package com.sanigest.customer.dtos;

import com.sanigest.customer.enums.CustomerSort;
import com.sanigest.customer.enums.CustomerStatus;

/**
 * Filtros del listado. {@code text} ya viene sin espacios en los extremos; puede ser un documento o un teléfono, por
 * eso {@code toString()} no lo incluye.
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
