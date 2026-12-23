package com.sanigest.billing.dtos;

import java.util.UUID;

/**
 * Lo que una factura necesita del cliente: nombre y documento (se guardan) y si está activo. SENSIBLE: el documento no
 * se registra.
 */
public record InvoiceCustomer(UUID id, String name, String taxId, boolean active) {

    @Override
    public String toString() {
        return "InvoiceCustomer[id=" + id + ", active=" + active + "]";
    }
}
