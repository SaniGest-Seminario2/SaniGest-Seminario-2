package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.IssuerDetails;
import com.sanigest.billing.enums.InvoiceReceiptType;

import java.util.Set;

/**
 * Datos de la empresa para emitir una factura y enviarla por correo ({@code GetInvoiceSender} de Company Service).
 *
 * @param companyName       nombre que muestra la factura
 * @param email             correo de contacto de la empresa; {@code null} si no tiene
 * @param emailOnIssue      si la empresa activó "Enviar factura por correo al emitir"
 * @param invoiceFooter     pie de factura; {@code null} si no hay
 * @param taxId             RNC o cédula de la empresa
 * @param electronicInvoicing si la modalidad de facturación de la empresa es electrónica
 * @param details           razón social, domicilio y correo; {@code null} si no se conocen
 * @param receiptSeries     series tradicionales ({@code B01}...) de los comprobantes que emite; vacío, todos
 */
public record InvoiceSender(String companyName, String email, boolean emailOnIssue, String invoiceFooter,
        String taxId, boolean electronicInvoicing, IssuerDetails details, Set<String> receiptSeries) {

    public InvoiceSender(String companyName, String email, boolean emailOnIssue, String invoiceFooter, String taxId,
            boolean electronicInvoicing) {
        this(companyName, email, emailOnIssue, invoiceFooter, taxId, electronicInvoicing, null, Set.of());
    }

    public InvoiceSender(String companyName, String email, boolean emailOnIssue, String invoiceFooter) {
        this(companyName, email, emailOnIssue, invoiceFooter, null, false);
    }

    public boolean issues(InvoiceReceiptType type) {
        return receiptSeries.isEmpty() || receiptSeries.contains(type.series(false));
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
