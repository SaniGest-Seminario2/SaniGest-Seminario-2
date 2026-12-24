package com.sanigest.gateway.dtos;

/**
 * Fila del listado de clientes. {@code outstandingBalance} es siempre {@code null}: Customer Service no conoce las
 * facturas; el saldo se pide a {@code /receivables/customer-balances}.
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
