package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * Ficha de una compra, gasto o activo. Dinero, cantidades y tasas son cadenas decimales; los opcionales sin valor son
 * {@code null}. {@code paymentStatus} es {@code null} en los borradores. {@code paymentMethod} y {@code paymentAccount} (id)
 * solo están en los de contado que los registraron. {@code credited} y {@code debited} suman sus notas de proveedor;
 * {@code total} es el de la factura. {@code isrWithheld} e {@code itbisWithheld} es lo retenido en sus pagos.
 */
public record PurchaseBody(
    String id,
    long companyId,
    String number,
    String type,
    String status,
    String supplierId,
    String supplierName,
    String documentDate,
    String supplierInvoiceNumber,
    String receiptType,
    String ncf,
    String paymentCondition,
    String dueDate,
    String notes,
    String paymentMethod,
    String paymentAccount,
    String paymentReference,
    List<PurchaseLineBody> lines,
    String receptionStatus,
    String warehouse,
    String assetCategory,
    PurchaseExpenseBody expense,
    String costType,
    String goodsAmount,
    String servicesAmount,
    String subtotal,
    String discount,
    String itbis,
    String total,
    String credited,
    String debited,
    String balance,
    String paymentStatus,
    long version,
    String createdBy,
    Instant createdAt,
    Instant updatedAt,
    String isrWithheld,
    String itbisWithheld,
    PurchaseTaxesBody taxes
) {

    /** Sin NCF, notas ni importes: un log accidental no debe registrar datos fiscales. */
    @Override
    public String toString() {
        return "PurchaseBody[id=" + id + ", type=" + type + ", status=" + status + "]";
    }
}
