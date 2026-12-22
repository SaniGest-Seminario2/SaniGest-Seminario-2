package com.sanigest.gateway.dtos;

/**
 * Fila del listado de clientes. {@code outstandingBalance} es {@code null} hasta que exista Cuentas por cobrar.
 * SENSIBLE: documento y teléfono.
 */
public record CustomerListItemBody(
    String id,
    String customerType,
    String fullName,
    String taxId,
    String primaryPhone,
    String paymentTerm,
    String status,
    String outstandingBalance
) {

    @Override
    public String toString() {
        return "CustomerListItemBody[id=" + id + "]";
    }
}
