package com.sanigest.purchasing.dtos.command;

import com.sanigest.purchasing.enums.type.PurchaseType;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Row of an import of opening balances. {@code supplierTaxId} takes precedence over
 * {@code supplierName}.
 *
 * @param itbis part of {@code balance} that is ITBIS
 */
public record OpeningPayable(String supplierTaxId, String supplierName, PurchaseType type, String number,
    LocalDate documentDate, LocalDate dueDate, BigDecimal balance, BigDecimal itbis) {

    /** No personal data or amounts. */
    @Override
    public String toString() {
        return "OpeningPayable[number=" + number + "]";
    }
}
