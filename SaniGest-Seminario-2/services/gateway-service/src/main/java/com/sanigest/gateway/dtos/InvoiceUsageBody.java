package com.sanigest.gateway.dtos;

/** Invoices issued in the current month; {@code max} is {@code null} if the plan does not limit them. */
public record InvoiceUsageBody(int used, Integer max) {}
