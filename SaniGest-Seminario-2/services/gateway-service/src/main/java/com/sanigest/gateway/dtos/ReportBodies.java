package com.sanigest.gateway.dtos;

import java.util.List;

/** Respuestas REST de los reportes financieros ({@code /companies/{companyId}/reports/...}). Dinero como texto decimal. */
public final class ReportBodies {

    private ReportBodies() {}

    public record Range(String from, String to) {}

    public record CategoryTotal(String category, String total) {}

    /** {@code expenses} lleva los códigos de categoría de compras; los otros ingresos y egresos, su texto. */
    public record IncomeStatement(Range range, String sales, String discounts, String netSales, String costOfSales,
            String grossProfit, List<CategoryTotal> expenses, String totalExpenses, String operatingProfit,
            List<CategoryTotal> otherIncome, String totalOtherIncome, List<CategoryTotal> otherExpenses,
            String totalOtherExpenses, String profitBeforeTax, Uncosted uncosted) {}

    /** Ventas de productos sin ninguna compra registrada: su costo no se conoce y no se resta. */
    public record Uncosted(String sales, int products) {}

    /** Una sección del flujo; {@code net} = entradas − salidas. */
    public record Activity(List<CategoryTotal> income, List<CategoryTotal> expense, String totalIncome,
            String totalExpense, String net) {}

    /** Saldos {@code null} si ninguna cuenta tiene saldo en el período. */
    public record CashFlow(Range range, Activity operating, Activity investing, Activity financing, String net,
            String openingBalance, String closingBalance) {}
}
