package com.sanigest.billing.dtos.command;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Row of a bank statement being imported.
 *
 * @param reference  {@code ""} if it has none
 * @param amount     signed: positive, it comes into the account
 * @param occurrence 1, 2… among the file's identical lines: that way two equal charges on the same day are two
 */
public record StatementRow(LocalDate date, String description, String reference, BigDecimal amount, int occurrence) {

    /** No texts or amounts. */
    @Override
    public String toString() {
        return "StatementRow[date=" + date + "]";
    }
}
