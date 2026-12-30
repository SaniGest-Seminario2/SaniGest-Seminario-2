package com.sanigest.gateway.dtos;

/** Totals of the issued invoices that match the filter (not only the page; without drafts). */
public record InvoiceTotalsBody(String invoiced, String collected, String outstanding, long count) {}
