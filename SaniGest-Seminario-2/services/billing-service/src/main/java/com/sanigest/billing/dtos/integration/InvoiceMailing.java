package com.sanigest.billing.dtos.integration;

import java.util.Objects;

/**
 * Emailing of an invoice being issued: to whom and on behalf of which company. {@code InvoiceFacade} resolves it
 * before the transaction; {@code InvoiceService} records it in the outbox together with the issue. SENSITIVE: it is
 * not logged.
 */
public record InvoiceMailing(String recipientEmail, InvoiceSender sender) {

    public InvoiceMailing {
        Objects.requireNonNull(recipientEmail, "recipientEmail");
        Objects.requireNonNull(sender, "sender");
    }

    @Override
    public String toString() {
        return "InvoiceMailing[REDACTED]";
    }
}
