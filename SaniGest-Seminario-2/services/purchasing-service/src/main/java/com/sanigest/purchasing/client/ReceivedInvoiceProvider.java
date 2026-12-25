package com.sanigest.purchasing.client;

import com.sanigest.purchasing.entity.ReceivedInvoice;

/**
 * Quien recibe las facturas electrónicas de los proveedores y devuelve la respuesta de la empresa. Uno real entrega cada
 * documento con {@code ReceivedInvoiceService.receive}, que ignora los repetidos. Se elige en
 * {@code purchasing.electronic.provider}.
 */
public interface ReceivedInvoiceProvider {

    /** {@code true} solo en desarrollo: permite simular la llegada de una factura. */
    default boolean simulated() {
        return false;
    }

    /**
     * Comunica al emisor y a la DGII la aprobación o el rechazo. Ante cualquier excepción se reintenta: debe ser
     * idempotente por factura.
     */
    void respond(ReceivedInvoice invoice);
}
