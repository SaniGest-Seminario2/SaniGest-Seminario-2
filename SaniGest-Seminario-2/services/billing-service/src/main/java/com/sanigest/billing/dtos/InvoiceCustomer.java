package com.sanigest.billing.dtos;

import java.util.UUID;

/**
 * Lo que una factura necesita del cliente: nombre y documento (se guardan), si está activo y su correo (no se guarda en
 * la factura: solo sirve para enviarla al emitir). SENSIBLE: ni el documento ni el correo se registran.
 *
 * @param email {@code null} si el cliente no tiene correo
 */
public record InvoiceCustomer(UUID id, String name, String taxId, boolean active, String email) {

    public InvoiceCustomer(UUID id, String name, String taxId, boolean active) {
        this(id, name, taxId, active, null);
    }

    @Override
    public String toString() {
        return "InvoiceCustomer[id=" + id + ", active=" + active + "]";
    }
}
