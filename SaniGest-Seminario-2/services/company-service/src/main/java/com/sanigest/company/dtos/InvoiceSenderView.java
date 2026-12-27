package com.sanigest.company.dtos;

import com.sanigest.company.enums.FiscalReceiptType;

import java.util.List;

/**
 * Lo que Billing Service necesita de la empresa para enviar una factura: el nombre visible (nombre en facturas o, si
 * está vacío, el comercial), el correo de la empresa, si el envío al emitir está activado, el pie de
 * factura, su RNC, si factura electrónicamente y lo que la DGII exige en la impresa: razón social y domicilio. También los prefijos de sus
 * cotizaciones y recibos, los comprobantes que emite (vacío = todos), si los documentos llevan su correo y lo que incluye su plan.
 */
public record InvoiceSenderView(Long companyId, String displayName, String email, boolean emailInvoiceOnIssue,
        String invoiceFooter, String taxId, boolean electronicInvoicing, String legalName, String address,
        String municipality, String province, String quotePrefix, boolean collectionReminders,
        boolean bankReconciliation, String receiptPrefix, List<FiscalReceiptType> receiptTypes, boolean showContact) {}
