package com.sanigest.billing.dtos.view;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Payment reminder sent: to which email, how many receivables it covers and their sum. SENSITIVE: it is not logged. */
public record SentReminder(String recipientEmail, int documents, BigDecimal total, LocalDate sentOn) {

    @Override
    public String toString() {
        return "SentReminder[documents=" + documents + ", sentOn=" + sentOn + "]";
    }
}
