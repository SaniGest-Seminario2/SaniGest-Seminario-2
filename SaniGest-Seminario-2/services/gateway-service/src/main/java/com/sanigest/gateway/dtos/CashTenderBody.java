package com.sanigest.gateway.dtos;

/** Un medio de pago del cobro: {@code paymentId} es el cobro de factura creado ({@code null} si no aplicó importe). */
public record CashTenderBody(String method, String amount, String reference, String paymentId) {}
