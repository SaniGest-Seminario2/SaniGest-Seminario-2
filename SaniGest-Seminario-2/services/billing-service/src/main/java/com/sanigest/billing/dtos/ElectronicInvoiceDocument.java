package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.FiscalDocument;

/**
 * Factura o nota de crédito que se envía al proveedor de facturación electrónica. SENSIBLE: no se registra.
 *
 * @param issuerTaxId RNC de la empresa que factura
 * @param document    {@code Invoice} o {@code CreditNote} emitida, con e-NCF y las líneas cargadas
 * @param trackId     identificador del envío anterior; {@code null} si aún no se ha recibido
 */
public record ElectronicInvoiceDocument(String issuerTaxId, FiscalDocument document, String trackId) {

    @Override
    public String toString() {
        return "ElectronicInvoiceDocument[documentId=" + document.getId() + "]";
    }
}
