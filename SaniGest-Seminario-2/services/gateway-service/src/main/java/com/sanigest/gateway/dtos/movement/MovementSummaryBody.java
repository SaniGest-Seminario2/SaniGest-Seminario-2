package com.sanigest.gateway.dtos.movement;

import com.sanigest.contract.billing.v1.MovementCategory;
import com.sanigest.gateway.openapi.AllowedValues;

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
    @AllowedValues(of = MovementCategory.class) List<String> categories
) {

    public record DayFlow(String day, String income, String expense) {}

    public record CategoryTotal(@AllowedValues(of = MovementCategory.class) String category, String total) {}
}
