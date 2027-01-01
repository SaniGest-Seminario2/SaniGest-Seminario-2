package com.sanigest.gateway.dtos.receivable;

/** A customer's outstanding balance in accounts receivable (string with 2 decimals). */
public record CustomerBalanceBody(String customerId, String outstandingBalance) {}
