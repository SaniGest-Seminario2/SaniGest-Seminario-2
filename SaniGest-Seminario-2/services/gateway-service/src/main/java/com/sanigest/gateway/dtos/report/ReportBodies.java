package com.sanigest.gateway.dtos.report;

import com.sanigest.contract.billing.v1.MovementCategory;
import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** REST responses of the financial reports ({@code /companies/{companyId}/reports/...}). Money as decimal text. */
public final class ReportBodies {

    private ReportBodies() {}

    public record Range(String from, String to) {}

    /** {@code category}: the purchase category code. */
    public record CategoryTotal(String category, String total) {}

    public record MovementTotal(@AllowedValues(of = MovementCategory.class) String category, String total) {}

    public record IncomeStatement(Range range, String sales, String discounts, String netSales, String costOfSales,
            String grossProfit, List<CategoryTotal> expenses, String totalExpenses, String operatingProfit,
            List<MovementTotal> otherIncome, String totalOtherIncome, List<MovementTotal> otherExpenses,
            String totalOtherExpenses, String profitBeforeTax, Uncosted uncosted) {}

    /** Sales of products without any purchase recorded: their cost is unknown and is not subtracted. */
    public record Uncosted(String sales, int products) {}

    /** A section of the flow; {@code net} = money in − money out. */
    public record Activity(List<MovementTotal> income, List<MovementTotal> expense, String totalIncome,
            String totalExpense, String net) {}

    /** Balances {@code null} if no account has a balance in the period. */
    public record CashFlow(Range range, Activity operating, Activity investing, Activity financing, String net,
            @Nullable String openingBalance, @Nullable String closingBalance) {}
}
