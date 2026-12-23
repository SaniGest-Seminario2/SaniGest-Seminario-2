package com.sanigest.billing.dtos;

/**
 * Datos de la empresa para enviar una factura por correo ({@code GetInvoiceSender} de Company Service).
 *
 * @param companyName       nombre que muestra la factura
 * @param email             correo de contacto de la empresa; {@code null} si no tiene
 * @param emailOnIssue      si la empresa activó "Enviar factura por correo al emitir"
 * @param invoiceFooter     pie de factura; {@code null} si no hay
 */
public record InvoiceSender(String companyName, String email, boolean emailOnIssue, String invoiceFooter) {

    /** Sin correo ni pie. */
    @Override
    public String toString() {
        return "InvoiceSender[emailOnIssue=" + emailOnIssue + "]";
    }
}
