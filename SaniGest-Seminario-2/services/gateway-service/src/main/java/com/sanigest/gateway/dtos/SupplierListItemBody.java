package com.sanigest.gateway.dtos;

/**
 * Fila del listado de proveedores. {@code outstandingBalance} (cadena con 2 decimales) es lo que se le debe en Cuentas
 * por pagar; {@code null} si el usuario no puede verlas.
 */
public record SupplierListItemBody(
    String id,
    String name,
    String taxId,
    String contactName,
    String phone,
    String category,
    String paymentTerm,
    String status,
    String outstandingBalance
) {

    /** Sin documento, contacto ni teléfono: un log accidental no debe registrar datos personales. */
    @Override
    public String toString() {
        return "SupplierListItemBody[id=" + id + ", status=" + status + "]";
    }
}
