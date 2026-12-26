package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Fila de una importación de saldos iniciales. {@code customerTaxId} manda sobre {@code customerName}.
 *
 * @param itbis parte de {@code balance} que es ITBIS
 */
public record OpeningReceivable(String customerTaxId, String customerName, String number, LocalDate issueDate,
    LocalDate dueDate, BigDecimal balance, BigDecimal itbis) {

    /** Sin datos personales ni importes. */
    @Override
    public String toString() {
        return "OpeningReceivable[number=" + number + "]";
    }
}
