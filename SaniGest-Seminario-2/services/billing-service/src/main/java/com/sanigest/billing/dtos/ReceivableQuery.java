package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.ReceivableAging;
import com.sanigest.billing.enums.ReceivableSort;
import com.sanigest.billing.enums.ReceivableStatusFilter;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Filtros del listado de cuentas por cobrar. {@code from}/{@code to} son sobre el vencimiento. {@code today} es la fecha
 * de negocio con la que se calculan vencidas y antigüedad (la misma para filtrar, sumar y mostrar). {@code text} no se
 * registra.
 */
public record ReceivableQuery(
    long companyId,
    int page,
    int size,
    String text,
    ReceivableStatusFilter status,
    ReceivableAging aging,
    UUID customerId,
    LocalDate from,
    LocalDate to,
    boolean includePaid,
    ReceivableSort sort,
    LocalDate today
) {

    public ReceivableQuery {
        text = text == null ? "" : text;
        sort = sort == null ? ReceivableSort.DUE_DATE_ASC : sort;
        Objects.requireNonNull(today, "today");
    }

    @Override
    public String toString() {
        return "ReceivableQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", status=" + status
            + ", aging=" + aging + ", from=" + from + ", to=" + to + ", includePaid=" + includePaid + ", sort=" + sort
            + "]";
    }
}
