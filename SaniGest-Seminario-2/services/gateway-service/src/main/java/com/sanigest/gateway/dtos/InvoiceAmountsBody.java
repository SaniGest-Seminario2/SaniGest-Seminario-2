package com.sanigest.gateway.dtos;

/** Importes de una factura, calculados por el servicio (HALF_UP a 2 decimales por línea). */
public record InvoiceAmountsBody(String subtotal, String discount, String itbis, String total) {}
