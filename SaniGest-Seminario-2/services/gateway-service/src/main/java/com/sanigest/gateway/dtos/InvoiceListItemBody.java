package com.sanigest.gateway.dtos;

/**
 * Fila del listado de facturas; {@code dueDate} es {@code null} con CASH y {@code paymentStatus} en borradores.
 * {@code electronicStatus} es {@code null} si no es electrónica. */
public record InvoiceListItemBody(
    String id,
    String number,
    String customerId,
    String customerName,
    String issueDate,
    String dueDate,
    String paymentCondition,
    String total,
    String balance,
    String paymentStatus,
    String status,
    String electronicStatus,
    String credited
) {}
