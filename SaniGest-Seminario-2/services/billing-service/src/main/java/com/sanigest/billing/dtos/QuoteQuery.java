package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.QuoteStatus;

import java.time.LocalDate;

/**
 * Filtros del listado; {@code text} no se registra.
 *
 * @param status {@code null} para todas
 * @param today  separa las abiertas de las vencidas
 */
public record QuoteQuery(long companyId, int page, int size, String text, QuoteStatus status, LocalDate today) {

    @Override
    public String toString() {
        return "QuoteQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", status=" + status + "]";
    }
}
