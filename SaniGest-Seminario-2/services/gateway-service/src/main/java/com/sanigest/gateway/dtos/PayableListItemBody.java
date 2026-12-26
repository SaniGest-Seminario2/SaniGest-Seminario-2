package com.sanigest.gateway.dtos;

/**
 * Fila del listado de cuentas por pagar (una compra, un gasto o un activo registrado a crédito o, con
 * {@code openingBalance}, un saldo inicial, sin compra que abrir). Dinero como string con 2 decimales; {@code supplierInvoiceNumber} y {@code ncf} son {@code null} si no tienen. {@code paid} es
 * {@code total + debited - credited - balance}: las notas del proveedor cambian la deuda, no son pagos.
 */
public record PayableListItemBody(
    String purchaseId,
    String purchaseNumber,
    String type,
    String concept,
    int lineCount,
    String supplierId,
    String supplierName,
    String supplierInvoiceNumber,
    String ncf,
    String documentDate,
    String dueDate,
    String total,
    String credited,
    String debited,
    String paid,
    String balance,
    String paymentStatus,
    int daysOverdue,
    boolean openingBalance
) {}
