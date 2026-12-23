package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.PaymentCondition;
import com.sanigest.billing.enums.PaymentStatus;
import com.sanigest.billing.enums.SaleSort;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Filtros del listado de ventas (facturas emitidas). {@code from}/{@code to} son sobre la fecha de emisión, ambos
 * incluidos; {@code null} = sin límite. {@code text} no se registra.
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
