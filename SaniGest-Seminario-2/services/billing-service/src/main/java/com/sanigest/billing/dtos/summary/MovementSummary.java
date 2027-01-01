package com.sanigest.billing.dtos.summary;

import com.sanigest.billing.enums.category.MovementCategory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Summary of the whole filter, without internal transfers. {@code byDay} goes from the oldest day to the most
 * recent; {@code expensesByCategory}, from highest to lowest; {@code categories}, without applying the category
 * filter.
 */
public record MovementSummary(
    BigDecimal income,
    BigDecimal expense,
    List<DayFlow> byDay,
    List<CategoryTotal> expensesByCategory,
    List<MovementCategory> categories
) {

    public BigDecimal net() {
        return income.subtract(expense);
    }

    public record DayFlow(LocalDate day, BigDecimal income, BigDecimal expense) {}

    public record CategoryTotal(MovementCategory category, BigDecimal total) {}
}
