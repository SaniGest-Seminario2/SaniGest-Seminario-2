package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Fila de un estado de cuenta que se importa.
 *
 * @param reference  {@code ""} si no trae
 * @param amount     con signo: positivo, entra en la cuenta
 * @param occurrence 1, 2… entre las líneas idénticas del archivo: así dos cargos iguales del mismo día son dos
 */
public record StatementRow(LocalDate date, String description, String reference, BigDecimal amount, int occurrence) {

    /** Sin textos ni importes. */
    @Override
    public String toString() {
        return "StatementRow[date=" + date + "]";
    }
}
