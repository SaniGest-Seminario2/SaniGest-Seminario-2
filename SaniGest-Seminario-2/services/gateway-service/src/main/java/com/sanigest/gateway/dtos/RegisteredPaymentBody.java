package com.sanigest.gateway.dtos;

/** Respuesta del cobro: el recibo y el estado de la factura después de aplicarlo. */
public record RegisteredPaymentBody(PaymentBody payment, String balance, String paymentStatus, long invoiceVersion,
    String isrWithheld, String itbisWithheld) {}
