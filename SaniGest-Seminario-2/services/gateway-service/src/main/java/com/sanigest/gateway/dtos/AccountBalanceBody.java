package com.sanigest.gateway.dtos;

/**
 * Money account with its opening balance and its balances in the queried period. The last four fields are
 * {@code null} when there is no data (docs/movement-api.md).
 */
public record AccountBalanceBody(String id, String name, String type, boolean active, String startingBalance,
        String startingDate, String openingBalance, String closingBalance) {}
