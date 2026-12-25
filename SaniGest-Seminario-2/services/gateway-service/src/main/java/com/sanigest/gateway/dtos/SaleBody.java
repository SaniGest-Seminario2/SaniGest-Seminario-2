package com.sanigest.gateway.dtos;

/** Una venta (factura emitida): fila del listado y respuesta de la ficha. Dinero como string con 2 decimales. */
public record SaleBody(
    String invoiceId,
    String number,
    String ncf,
    String receiptType,
    String customerId,
    String customerName,
    String issueDate,
    String paymentCondition,
    String total,
    String collected,
    String balance,
    String paymentStatus,
    String credited
) {}
