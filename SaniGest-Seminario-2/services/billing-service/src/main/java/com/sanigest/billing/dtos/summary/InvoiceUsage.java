package com.sanigest.billing.dtos.summary;

/** Invoices issued in the current month and those the plan includes ({@code max} 0 = no limit). */
public record InvoiceUsage(int used, int max) {}
