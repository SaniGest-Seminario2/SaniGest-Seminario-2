package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * Ficha de una factura. Dinero, cantidades y tasas son cadenas decimales; los opcionales sin valor son {@code null}.
 * {@code ncf} y {@code paymentStatus} son {@code null} en los borradores; {@code credited} es la suma de sus notas de crédito; {@code electronic}, si no es electrónica. {@code paymentMethod} y
 * {@code paymentAccount} (id) solo están en las de contado que los registraron. {@code isrWithheld} e
 * {@code itbisWithheld} es lo que retuvo el cliente en sus cobros; {@code quote}, la cotización de la que salió, y
 * {@code recurringInvoiceId}, la factura recurrente que la creó. {@code taxes} está dentro del total.
 */
public record InvoiceBody(
    String id,
    long companyId,
    String number,
    String status,
    String receiptType,
    String ncf,
    String customerId,
    String customerName,
    String customerTaxId,
    String paymentCondition,
    String issueDate,
    String dueDate,
    String notes,
    String paymentMethod,
    String paymentAccount,
    String paymentReference,
    List<InvoiceLineBody> lines,
    InvoiceAmountsBody totals,
    String balance,
    String paymentStatus,
    long version,
    Instant createdAt,
    Instant updatedAt,
    ElectronicInvoiceBody electronic,
    String issuerName,
    String issuerTaxId,
    String credited,
    IssuerDetailsBody issuer,
    String ncfExpiresOn,
    String isrWithheld,
    String itbisWithheld,
    DocumentRefBody quote,
    String recurringInvoiceId,
    String incomeType,
    SaleTaxesBody taxes
) {

    /** Sin NCF, documento, notas ni importes: un log accidental no debe registrar datos fiscales. */
    @Override
    public String toString() {
        return "InvoiceBody[id=" + id + ", status=" + status + "]";
    }
}
