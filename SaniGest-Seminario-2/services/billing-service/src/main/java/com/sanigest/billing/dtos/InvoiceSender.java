package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.IssuerDetails;

/**
 * Datos de la empresa para emitir una factura y enviarla por correo ({@code GetInvoiceSender} de Company Service).
 *
 * @param companyName       nombre que muestra la factura
 * @param email             correo de contacto de la empresa; {@code null} si no tiene
 * @param emailOnIssue      si la empresa activó "Enviar factura por correo al emitir"
 * @param invoiceFooter     pie de factura; {@code null} si no hay
 * @param taxId             RNC o cédula de la empresa
 * @param electronicInvoicing si la modalidad de facturación de la empresa es electrónica
 * @param details           razón social y domicilio; {@code null} si no se conocen
 */
public record InvoiceSender(String companyName, String email, boolean emailOnIssue, String invoiceFooter,
        String taxId, boolean electronicInvoicing, IssuerDetails details) {

    public InvoiceSender(String companyName, String email, boolean emailOnIssue, String invoiceFooter, String taxId,
            boolean electronicInvoicing) {
        this(companyName, email, emailOnIssue, invoiceFooter, taxId, electronicInvoicing, null);
    }

    public InvoiceSender(String companyName, String email, boolean emailOnIssue, String invoiceFooter) {
        this(companyName, email, emailOnIssue, invoiceFooter, null, false);
    }

    /** Quien emite. @param electronicAvailable si hay un proveedor de facturación electrónica configurado */
    public InvoiceIssuer issuer(boolean electronicAvailable) {
        return new InvoiceIssuer(companyName, taxId, electronicAvailable && electronicInvoicing, details);
    }

    /** Sin correo ni pie. */
    @Override
    public String toString() {
        return "InvoiceSender[emailOnIssue=" + emailOnIssue + "]";
    }
}
