package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.entity.ReceivedInvoice;

import java.util.UUID;

/**
 * Factura recibida con lo que ya hay de ella en la empresa.
 *
 * @param supplierId proveedor con el RNC del emisor; {@code null} si no está registrado
 * @param purchase compra, gasto o activo de ese proveedor con el mismo e-NCF; {@code null} si aún no se registra
 */
public record ReceivedInvoiceView(ReceivedInvoice invoice, UUID supplierId, PurchaseLink purchase) {

    public record PurchaseLink(UUID supplierId, String ncf, UUID id, String number) {}
}
