package com.sanigest.billing.dtos;

import java.util.Objects;

/**
 * Envío por correo de una factura que se emite: a quién y en nombre de qué empresa. Lo resuelve {@code InvoiceFacade}
 * antes de la transacción; {@code InvoiceService} lo registra en el outbox junto con la emisión. SENSIBLE: no se
 * registra.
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
