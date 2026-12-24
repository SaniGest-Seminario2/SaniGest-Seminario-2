package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.MovementOrigin;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.billing.enums.PaymentMethod;

import java.time.LocalDate;

/**
 * Filtros de ingresos y egresos. {@code from}/{@code to} son sobre la fecha del movimiento, ambos incluidos;
 * {@code null} = sin límite. {@code text} no se registra.
 */
public record MovementQuery(
    long companyId,
    int page,
    int size,
    String text,
    LocalDate from,
    LocalDate to,
    MovementType type,
    MovementOrigin origin,
    PaymentMethod method,
    String category
) {

    public MovementQuery {
        text = text == null ? "" : text;
    }

    /** El mismo filtro sin {@code category}: da las opciones del filtro Categoría. */
    public MovementQuery withoutCategory() {
        return new MovementQuery(companyId, page, size, text, from, to, type, origin, method, null);
    }

    @Override
    public String toString() {
        return "MovementQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", from=" + from
            + ", to=" + to + ", type=" + type + ", origin=" + origin + ", method=" + method + "]";
    }
}
