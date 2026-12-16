package com.sanigest.gateway.dtos;

/**
 * Fila del listado de proveedores. {@code outstandingBalance} (cadena con 2 decimales) vendrá de Cuentas por pagar
 * (finance-service); mientras ese servicio no exista es siempre {@code null}.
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
