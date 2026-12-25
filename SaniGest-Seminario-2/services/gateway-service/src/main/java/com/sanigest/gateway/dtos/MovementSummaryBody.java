package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * Resumen de ingresos y egresos, sin transferencias internas. {@code openingBalance} y {@code closingBalance} suman las
 * cuentas con saldo y son {@code null} si ninguna lo tiene (docs/movement-api.md).
 */
public record MovementSummaryBody(String income, String expense, String net, String openingBalance,
        String closingBalance, List<DayFlow> byDay, List<CategoryTotal> expensesByCategory, List<String> categories) {

    public record DayFlow(String day, String income, String expense) {}

    public record CategoryTotal(String category, String total) {}
}
