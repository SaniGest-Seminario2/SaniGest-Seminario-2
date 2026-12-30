package com.sanigest.gateway.dtos;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Income and expense summary, without internal transfers. {@code openingBalance} and {@code closingBalance} add up the
 * accounts with a balance and are {@code null} if none has one (docs/movement-api.md).
 */
public record MovementSummaryBody(
    String income,
    String expense,
    String net,
    @Nullable String openingBalance,
    @Nullable String closingBalance,
    List<DayFlow> byDay,
    List<CategoryTotal> expensesByCategory,
    List<String> categories
) {

    public record DayFlow(String day, String income, String expense) {}

    public record CategoryTotal(String category, String total) {}
}
