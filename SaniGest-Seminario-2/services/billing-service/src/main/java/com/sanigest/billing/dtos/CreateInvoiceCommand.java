package com.sanigest.billing.dtos;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/**
 * Alta idempotente: la misma {@code idempotencyKey} en la empresa devuelve la factura creada la primera vez.
 *
 * @param invoicesPerMonth facturas al mes que incluye el plan de la empresa; 0 = sin límite
 * @param issuer           empresa que emite; {@code null} en un borrador
 */
public record CreateInvoiceCommand(InvoiceCommand values, UUID idempotencyKey, int invoicesPerMonth,
        InvoiceIssuer issuer) {

    public CreateInvoiceCommand {
        Objects.requireNonNull(values, "values");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
    }

    public CreateInvoiceCommand(InvoiceCommand values, UUID idempotencyKey) {
        this(values, idempotencyKey, 0);
    }

    public CreateInvoiceCommand(InvoiceCommand values, UUID idempotencyKey, int invoicesPerMonth) {
        this(values, idempotencyKey, invoicesPerMonth, null);
    }

    /**
     * Id de la factura, derivado de la clave: los reintentos y los envíos simultáneos con la misma clave comparten la
     * reserva de existencias, que se identifica por la factura.
     */
    public UUID invoiceId() {
        return UUID.nameUUIDFromBytes(("invoice:" + companyId() + ":" + idempotencyKey).getBytes(StandardCharsets.UTF_8));
    }

    /** RNC de la empresa si factura electrónicamente; {@code null} con NCF tradicional. */
    public String electronicIssuer() {
        return issuer != null && issuer.electronic() ? issuer.taxId() : null;
    }

    public long companyId() {
        return values.companyId();
    }
}
