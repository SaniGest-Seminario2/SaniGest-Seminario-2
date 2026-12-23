package com.sanigest.company.dtos;

/**
 * Lo que Billing Service necesita de la empresa para enviar una factura: el nombre visible (nombre en facturas o, si
 * está vacío, el comercial), el correo de la empresa, si el envío al emitir está activado y el pie de factura.
 */
public record InvoiceSenderView(Long companyId, String displayName, String email, boolean emailInvoiceOnIssue,
        String invoiceFooter) {}
