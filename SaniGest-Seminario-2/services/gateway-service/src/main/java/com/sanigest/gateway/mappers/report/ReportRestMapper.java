package com.sanigest.gateway.mappers.report;

import com.sanigest.contract.analytics.v1.IncomeStatementResponse;
import com.sanigest.contract.billing.v1.CashFlowActivity;
import com.sanigest.contract.billing.v1.CashFlowLine;
import com.sanigest.contract.billing.v1.CashFlowRequest;
import com.sanigest.contract.billing.v1.CashFlowResponse;
import com.sanigest.contract.billing.v1.MovementCategory;
import com.sanigest.contract.billing.v1.MovementType;
import com.sanigest.gateway.dtos.report.ReportBodies;
import com.sanigest.gateway.dtos.report.ReportBodies.CategoryTotal;
import com.sanigest.gateway.dtos.report.ReportBodies.MovementTotal;
import com.sanigest.gateway.mappers.movement.MovementRestMapper;

import io.grpc.Status;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Predicate;

/** Builds the financial reports with the figures from Analytics Service and Billing Service. */
public final class ReportRestMapper {

    private ReportRestMapper() {}

    /**
     * Operating result from Analytics plus the other income and expenses: the operating manual movements. Those from
     * partners and loans are not a result, and the others are already in the sales, the cost and the expenses.
     */
    public static ReportBodies.IncomeStatement incomeStatement(IncomeStatementResponse response,
        CashFlowResponse flow) {
        requireKnown(flow);
        var income = toLines(flow, cashFlowLine -> isOther(cashFlowLine)
            && cashFlowLine.getType() == MovementType.MOVEMENT_TYPE_INCOME);
        var expense = toLines(flow, cashFlowLine -> isOther(cashFlowLine)
            && cashFlowLine.getType() == MovementType.MOVEMENT_TYPE_EXPENSE);
        return new ReportBodies.IncomeStatement(
            new ReportBodies.Range(response.getRange().getFrom(), response.getRange().getTo()), response.getSales(),
            response.getDiscounts(),
            response.getNetSales(), response.getCostOfSales(), response.getGrossProfit(),
            response.getExpensesList().stream()
            .map(expenseTotal -> new CategoryTotal(expenseTotal.getCategory(), expenseTotal.getTotal())).toList(),
            response.getTotalExpenses(), response.getOperatingProfit(), income, formatMoney(sum(income)), expense,
            formatMoney(sum(expense)),
            formatMoney(new BigDecimal(response.getOperatingProfit()).add(sum(income)).subtract(sum(expense))),
            new ReportBodies.Uncosted(response.getUncostedSales(), response.getUncostedProducts()));
    }

    public static ReportBodies.CashFlow cashFlow(CashFlowRequest request, CashFlowResponse flow) {
        requireKnown(flow);
        var operating = toActivity(flow, CashFlowActivity.CASH_FLOW_ACTIVITY_OPERATING);
        var investing = toActivity(flow, CashFlowActivity.CASH_FLOW_ACTIVITY_INVESTING);
        var financing = toActivity(flow, CashFlowActivity.CASH_FLOW_ACTIVITY_FINANCING);
        return new ReportBodies.CashFlow(new ReportBodies.Range(request.getFrom(), request.getTo()), operating,
            investing, financing, formatMoney(new BigDecimal(operating.net()).add(new BigDecimal(investing.net()))
                .add(new BigDecimal(financing.net()))),
            emptyToNull(flow.getOpeningBalance()), emptyToNull(flow.getClosingBalance()));
    }

    /** Paying the DGII is not an expense: the ITBIS and what was withheld belong to it, and the result is before taxes. */
    private static boolean isOther(CashFlowLine line) {
        return line.getManual() && line.getCategory() != MovementCategory.MOVEMENT_CATEGORY_TAX_PAYMENT
            && line.getActivity() == CashFlowActivity.CASH_FLOW_ACTIVITY_OPERATING;
    }

    private static ReportBodies.Activity toActivity(CashFlowResponse flow, CashFlowActivity activity) {
        var income = toLines(flow, cashFlowLine -> cashFlowLine.getActivity() == activity
            && cashFlowLine.getType() == MovementType.MOVEMENT_TYPE_INCOME);
        var expense = toLines(flow,
            cashFlowLine -> cashFlowLine.getActivity() == activity
            && cashFlowLine.getType() == MovementType.MOVEMENT_TYPE_EXPENSE);
        return new ReportBodies.Activity(income, expense, formatMoney(sum(income)), formatMoney(sum(expense)),
            formatMoney(sum(income).subtract(sum(expense))));
    }

    private static List<MovementTotal> toLines(CashFlowResponse flow, Predicate<CashFlowLine> filter) {
        return flow.getLinesList().stream().filter(filter)
            .map(cashFlowLine -> new MovementTotal(MovementRestMapper.categoryName(cashFlowLine.getCategory()),
                cashFlowLine.getTotal())).toList();
    }

    /** A line that falls in no section would silently unbalance the report: misaligned contracts. */
    private static void requireKnown(CashFlowResponse flow) {
        for (var line : flow.getLinesList()) {
            boolean known = switch (line.getActivity()) {
                case CASH_FLOW_ACTIVITY_OPERATING, CASH_FLOW_ACTIVITY_INVESTING, CASH_FLOW_ACTIVITY_FINANCING -> true;
                default -> false;
            } && (line.getType() == MovementType.MOVEMENT_TYPE_INCOME
                || line.getType() == MovementType.MOVEMENT_TYPE_EXPENSE);
            if (!known) {
                throw Status.INTERNAL.withDescription("Unrecognized response from Billing Service")
                    .asRuntimeException();
            }
        }
    }

    private static BigDecimal sum(List<MovementTotal> lines) {
        return lines.stream().map(movementTotal -> new BigDecimal(movementTotal.total()))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String formatMoney(BigDecimal value) {
        return value.setScale(2).toPlainString();
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
