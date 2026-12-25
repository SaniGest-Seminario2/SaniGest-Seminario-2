package com.sanigest.billing.client;

import com.sanigest.billing.dtos.ElectronicInvoiceDocument;
import com.sanigest.billing.dtos.ElectronicInvoiceResult;
import com.sanigest.billing.entity.VoidedRange;

/**
 * Quien firma la factura electrónica, la envía a la DGII y consulta el resultado. Cambiar de proveedor es escribir otra
 * implementación y elegirla en {@code billing.electronic.provider}: ninguna otra clase lo conoce.
 * <p>
 * Llamadas remotas: siempre fuera de la transacción. Un envío puede repetirse si se perdió la respuesta, así que
 * {@link #submit} debe ser idempotente por e-NCF.
 */
public interface ElectronicInvoiceProvider {

    /** Con {@code true}, las facturas se marcan sin validez fiscal. */
    boolean simulated();

    /** @throws ElectronicProviderUnavailableException si no hay respuesta; se reintenta más tarde */
    ElectronicInvoiceResult submit(ElectronicInvoiceDocument document);

    /**
     * Resultado de un envío que quedó en proceso ({@code document.trackId()}).
     *
     * @throws ElectronicProviderUnavailableException si no hay respuesta; se reintenta más tarde
     */
    ElectronicInvoiceResult status(ElectronicInvoiceDocument document);

    /**
     * Comunica que unos e-NCF no se usarán. Se repite mientras el resultado no sea final: debe ser idempotente por rango.
     *
     * @throws ElectronicProviderUnavailableException si no hay respuesta; se reintenta más tarde
     */
    ElectronicVoidResult voidRange(VoidedRange range);
}
