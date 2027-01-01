package com.sanigest.billing.dtos.integration;

import com.sanigest.billing.entity.FiscalDocument;

/**
 * Invoice or credit note sent to the electronic invoicing provider. SENSITIVE: it is not logged.
 *
 * @param issuerTaxId RNC of the invoicing company
 * @param document    issued {@code Invoice} or {@code CreditNote}, with its e-NCF and the lines loaded
 * @param trackId     identifier of the previous submission; {@code null} if it has not been received yet
 */
public record ElectronicInvoiceDocument(String issuerTaxId, FiscalDocument document, String trackId) {

    @Override
    public String toString() {
        return "ElectronicInvoiceDocument[documentId=" + document.getId() + "]";
    }
}
