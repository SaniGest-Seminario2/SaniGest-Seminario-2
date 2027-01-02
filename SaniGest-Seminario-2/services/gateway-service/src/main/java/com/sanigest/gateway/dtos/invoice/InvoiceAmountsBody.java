package com.sanigest.gateway.dtos.invoice;

/** An invoice's amounts, calculated by the service (HALF_UP to 2 decimals per line). */
public record InvoiceAmountsBody(String subtotal, String discount, String itbis, String total) {}
