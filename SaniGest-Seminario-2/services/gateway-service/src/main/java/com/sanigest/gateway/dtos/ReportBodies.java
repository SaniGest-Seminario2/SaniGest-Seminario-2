package com.sanigest.gateway.dtos;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** REST responses of the financial reports ({@code /companies/{companyId}/reports/...}). Money as decimal text. */
public final class ReportBodies {

    private ReportBodies() {}

    public record Range(String from, String to) {}

    public record CategoryTotal(String category, String total) {}

    /** {@code expenses} carries the purchase category codes; the other income and expenses, their text. */
    public record IncomeStatement(Range range, String sales, String discounts, String netSales, String costOfSales,
            String grossProfit, List<CategoryTotal> expenses, String totalExpenses, String operatingProfit,
            List<CategoryTotal> otherIncome, String totalOtherIncome, List<CategoryTotal> otherExpenses,
            String totalOtherExpenses, String profitBeforeTax, Uncosted uncosted) {}

    /** Sales of products without any purchase recorded: their cost is unknown and is not subtracted. */
    public record Uncosted(String sales, int products) {}

    /** A section of the flow; {@code net} = money in − money out. */
    public record Activity(List<CategoryTotal> income, List<CategoryTotal> expense, String totalIncome,
            String totalExpense, String net) {}

    /** Balances {@code null} if no account has a balance in the period. */
    public record CashFlow(Range range, Activity operating, Activity investing, Activity financing, String net,
            @Nullable String openingBalance, @Nullable String closingBalance) {}
}
