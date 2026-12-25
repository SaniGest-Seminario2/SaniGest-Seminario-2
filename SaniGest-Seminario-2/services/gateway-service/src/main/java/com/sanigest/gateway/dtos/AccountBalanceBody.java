package com.sanigest.gateway.dtos;

/**
 * Cuenta de dinero con su saldo de partida y sus saldos en el período consultado. Los cuatro últimos campos son
 * {@code null} cuando no hay dato (docs/movement-api.md).
 */
public record AccountBalanceBody(String id, String name, String type, boolean active, String startingBalance,
        String startingDate, String openingBalance, String closingBalance) {}
