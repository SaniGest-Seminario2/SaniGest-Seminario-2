package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * Ficha: los campos de la fila, la versión de la factura y el historial de cobros (vacío sin PAYMENTS_READ).
 * {@code isrWithheld} e {@code itbisWithheld}, lo que retuvo el cliente, están incluidos en {@code collected};
 * {@code isrWithholdable} e {@code itbisWithholdable} son lo más que puede retener todavía.
 */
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
    String credited,
    String isrWithheld,
    String itbisWithheld,
    String isrWithholdable,
    String itbisWithholdable,
    boolean openingBalance,
    /** Último recordatorio de cobro enviado; {@code null} si ninguno. */
    String lastReminderOn
) {}
