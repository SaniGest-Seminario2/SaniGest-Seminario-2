package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.PayableAging;
import com.sanigest.purchasing.enums.PayableSort;
import com.sanigest.purchasing.enums.PayableStatusFilter;
import com.sanigest.purchasing.enums.PurchaseType;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Filtros del listado de cuentas por pagar. {@code from}/{@code to} son sobre el vencimiento. {@code today} es la fecha
 * de negocio con la que se calculan vencidas y antigüedad (la misma para filtrar, sumar y mostrar). {@code visibleTypes}
 * son los tipos que el usuario puede leer (lo decide la fachada); {@code type}, el filtro que eligió. {@code text} no se
 * registra.
 */
public record PayableQuery(
    long companyId,
    int page,
    int size,
    String text,
    PayableStatusFilter status,
    PayableAging aging,
    PurchaseType type,
    UUID supplierId,
    LocalDate from,
    LocalDate to,
    boolean includePaid,
    PayableSort sort,
    LocalDate today,
    Set<PurchaseType> visibleTypes
) {

    public PayableQuery {
        text = text == null ? "" : text;
        sort = sort == null ? PayableSort.DUE_DATE_ASC : sort;
        Objects.requireNonNull(today, "today");
        visibleTypes = visibleTypes == null || visibleTypes.isEmpty()
            ? EnumSet.allOf(PurchaseType.class) : EnumSet.copyOf(visibleTypes);
    }

    public PayableQuery withVisibleTypes(Set<PurchaseType> types) {
        return new PayableQuery(companyId, page, size, text, status, aging, type, supplierId, from, to, includePaid,
            sort, today, types);
    }

    @Override
    public String toString() {
        return "PayableQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", status=" + status
            + ", aging=" + aging + ", type=" + type + ", from=" + from + ", to=" + to + ", includePaid=" + includePaid
            + ", sort=" + sort + "]";
    }
}
