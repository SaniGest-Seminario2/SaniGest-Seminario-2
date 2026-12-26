package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.PurchaseType;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Fila de una importación de saldos iniciales. {@code supplierTaxId} manda sobre {@code supplierName}.
 *
 * @param itbis parte de {@code balance} que es ITBIS
 */
public record OpeningPayable(String supplierTaxId, String supplierName, PurchaseType type, String number,
    LocalDate documentDate, LocalDate dueDate, BigDecimal balance, BigDecimal itbis) {

    /** Sin datos personales ni importes. */
    @Override
    public String toString() {
        return "OpeningPayable[number=" + number + "]";
    }
}
