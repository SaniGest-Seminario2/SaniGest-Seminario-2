package com.sanigest.company.dtos;

/**
 * Lo que Billing Service necesita de la empresa para enviar una factura: el nombre visible (nombre en facturas o, si
 * está vacío, el comercial), el correo de la empresa, si el envío al emitir está activado, el pie de
 * factura, su RNC, si factura electrónicamente y lo que la DGII exige en la impresa: razón social y domicilio. También el prefijo de sus
 * cotizaciones y si su plan incluye los recordatorios de cobro.
 */
public record InvoiceSenderView(Long companyId, String displayName, String email, boolean emailInvoiceOnIssue,
        String invoiceFooter, String taxId, boolean electronicInvoicing, String legalName, String address,
        String municipality, String province, String quotePrefix, boolean collectionReminders,
        boolean bankReconciliation) {}
