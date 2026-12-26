package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.IssuerDetails;

/**
 * Empresa que emite la factura, tal como queda guardada e impresa.
 *
 * @param name       nombre que muestra la factura
 * @param taxId      RNC o cédula
 * @param electronic si la factura se envía a la DGII
 * @param details    razón social y domicilio; {@code null} si no se conocen
 */
public record InvoiceIssuer(String name, String taxId, boolean electronic, IssuerDetails details) {

    public InvoiceIssuer(String name, String taxId, boolean electronic) {
        this(name, taxId, electronic, null);
    }
}
