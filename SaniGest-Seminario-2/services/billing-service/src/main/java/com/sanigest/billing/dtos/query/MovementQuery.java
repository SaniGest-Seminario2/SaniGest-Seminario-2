package com.sanigest.billing.dtos.query;

import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.billing.enums.category.MovementOrigin;
import com.sanigest.billing.enums.type.MovementType;
import com.sanigest.billing.enums.type.PaymentMethod;

import java.time.LocalDate;

/**
 * Income and expense filters. {@code from}/{@code to} are on the movement date, both inclusive; {@code null}
 * = no limit. {@code text} is not logged.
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
    MovementCategory category
) {

    public MovementQuery {
        text = text == null ? "" : text;
    }

    /** The same filter without {@code category}: it gives the options of the category filter. */
    public MovementQuery withoutCategory() {
        return new MovementQuery(companyId, page, size, text, from, to, type, origin, method, null);
    }

    @Override
    public String toString() {
        return "MovementQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", from=" + from
            + ", to=" + to + ", type=" + type + ", origin=" + origin + ", method=" + method + "]";
    }
}
