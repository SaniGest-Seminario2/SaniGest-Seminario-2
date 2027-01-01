package com.sanigest.billing.dtos.command;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Row of an opening balance import. {@code customerTaxId} takes precedence over {@code customerName}.
 *
 * @param itbis part of {@code balance} that is ITBIS
 */
public record OpeningReceivable(String customerTaxId, String customerName, String number, LocalDate issueDate,
    LocalDate dueDate, BigDecimal balance, BigDecimal itbis) {

    /** No personal data or amounts. */
    @Override
    public String toString() {
        return "OpeningReceivable[number=" + number + "]";
    }
}
