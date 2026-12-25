package com.sanigest.gateway.dtos;

import java.util.List;

/** Ficha: los campos de la fila, la versión de la factura y el historial de cobros (vacío sin PAYMENTS_READ). */
public record ReceivableBody(
    String invoiceId,
    String invoiceNumber,
    String ncf,
    String customerId,
    String customerName,
    String issueDate,
    String dueDate,
    String total,
    String collected,
    String balance,
    String paymentStatus,
    int daysOverdue,
    long invoiceVersion,
    List<PaymentBody> payments,
    String credited
) {}
