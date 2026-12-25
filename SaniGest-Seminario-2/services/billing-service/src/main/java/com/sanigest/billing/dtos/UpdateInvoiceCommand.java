package com.sanigest.billing.dtos;

import java.util.Objects;
import java.util.UUID;

/**
 * Edición de un borrador con concurrencia optimista: {@code expectedVersion} es la que leyó el cliente.
 *
 * @param invoicesPerMonth facturas al mes que incluye el plan de la empresa; 0 = sin límite
 * @param issuer           empresa que emite; {@code null} en un borrador
 */
public record UpdateInvoiceCommand(UUID invoiceId, long expectedVersion, InvoiceCommand values, int invoicesPerMonth,
        InvoiceIssuer issuer) {

    public UpdateInvoiceCommand {
        Objects.requireNonNull(invoiceId, "invoiceId");
        Objects.requireNonNull(values, "values");
    }

    public UpdateInvoiceCommand(UUID invoiceId, long expectedVersion, InvoiceCommand values) {
        this(invoiceId, expectedVersion, values, 0);
    }

    public UpdateInvoiceCommand(UUID invoiceId, long expectedVersion, InvoiceCommand values, int invoicesPerMonth) {
        this(invoiceId, expectedVersion, values, invoicesPerMonth, null);
    }

    /** RNC de la empresa si factura electrónicamente; {@code null} con NCF tradicional. */
    public String electronicIssuer() {
        return issuer != null && issuer.electronic() ? issuer.taxId() : null;
    }

    public long companyId() {
        return values.companyId();
    }
}
