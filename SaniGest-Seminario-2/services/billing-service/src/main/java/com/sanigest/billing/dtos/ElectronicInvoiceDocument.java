package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.Invoice;

/**
 * Factura que se envía al proveedor de facturación electrónica. SENSIBLE: no se registra.
 *
 * @param issuerTaxId RNC de la empresa que factura
 * @param invoice     emitida, con e-NCF y las líneas cargadas
 * @param trackId     identificador del envío anterior; {@code null} si aún no se ha recibido
 */
public record ElectronicInvoiceDocument(String issuerTaxId, Invoice invoice, String trackId) {

    @Override
    public String toString() {
        return "ElectronicInvoiceDocument[invoiceId=" + invoice.getId() + "]";
    }
}
