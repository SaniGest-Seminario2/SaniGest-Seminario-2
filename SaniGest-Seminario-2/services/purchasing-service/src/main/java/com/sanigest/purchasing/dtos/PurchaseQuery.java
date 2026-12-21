package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.PurchaseListStatus;
import com.sanigest.purchasing.enums.PurchaseSort;
import com.sanigest.purchasing.enums.PurchaseType;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Set;

/**
 * Filtros del listado. {@code visibleTypes} son los tipos que el usuario puede leer (lo decide la fachada según sus
 * permisos); {@code type}, el filtro que eligió. {@code text} ya viene sin espacios en los extremos.
 */
public record PurchaseQuery(
    long companyId,
    int page,
    int size,
    String text,
    PurchaseType type,
    PurchaseListStatus status,
    LocalDate from,
    LocalDate to,
    PurchaseSort sort,
    Set<PurchaseType> visibleTypes
) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;
    public static final int MAX_PAGE = 10_000;
    public static final int MAX_TEXT = 100;

    public PurchaseQuery {
        text = text == null ? "" : text;
        visibleTypes = visibleTypes == null || visibleTypes.isEmpty()
            ? EnumSet.allOf(PurchaseType.class) : EnumSet.copyOf(visibleTypes);
    }

    public PurchaseQuery withVisibleTypes(Set<PurchaseType> types) {
        return new PurchaseQuery(companyId, page, size, text, type, status, from, to, sort, types);
    }
}
