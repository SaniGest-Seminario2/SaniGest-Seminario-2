package com.sanigest.purchasing.client.provider;

import com.sanigest.purchasing.entity.ReceivedInvoice;

/**
 * Whoever receives the suppliers' electronic invoices and returns the company's response. A real one delivers each
 * document with {@code ReceivedInvoiceService.receive}, which ignores repeated ones. It is chosen in
 * {@code purchasing.electronic.provider}.
 */
public interface ReceivedInvoiceProvider {

    /** {@code true} only in development: it allows simulating the arrival of an invoice. */
    default boolean simulated() {
        return false;
    }

    /**
     * Communicates the approval or the rejection to the issuer and to the DGII. On any exception it is retried:
     * it must be idempotent per invoice.
     */
    void respond(ReceivedInvoice invoice);
}
