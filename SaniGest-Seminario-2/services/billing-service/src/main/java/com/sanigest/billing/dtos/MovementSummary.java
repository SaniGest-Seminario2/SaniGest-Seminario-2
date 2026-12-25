package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Resumen de todo el filtro, sin transferencias internas. {@code byDay} va del día más antiguo al más reciente;
 * {@code expensesByCategory}, de mayor a menor; {@code categories}, sin aplicar el filtro de categoría.
 */
public record MovementSummary(
    BigDecimal income,
    BigDecimal expense,
    List<DayFlow> byDay,
    List<CategoryTotal> expensesByCategory,
    List<String> categories
) {

    public BigDecimal net() {
        return income.subtract(expense);
    }

    public record DayFlow(LocalDate day, BigDecimal income, BigDecimal expense) {}

    public record CategoryTotal(String category, BigDecimal total) {}
}
