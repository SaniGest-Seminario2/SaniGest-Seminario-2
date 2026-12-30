package com.sanigest.gateway.dtos;

/**
 * Row of income and expenses. {@code category} and {@code method} are {@code null} in an internal transfer;
 * {@code method}, also in cash sales and purchases that did not record it. {@code voided} ones do not count in any total.
 */
public record MovementBody(String id, String number, String date, String concept, String category, String type,
        String origin, String method, String amount, boolean voided) {}
