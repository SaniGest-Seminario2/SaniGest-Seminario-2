package com.sanigest.gateway.mappers;

import com.sanigest.contract.analytics.v1.IncomeStatementResponse;
import com.sanigest.contract.billing.v1.CashFlowActivity;
import com.sanigest.contract.billing.v1.CashFlowLine;
import com.sanigest.contract.billing.v1.CashFlowRequest;
import com.sanigest.contract.billing.v1.CashFlowResponse;
import com.sanigest.contract.billing.v1.MovementCategory;
import com.sanigest.contract.billing.v1.MovementType;
import com.sanigest.gateway.dtos.ReportBodies;
import com.sanigest.gateway.dtos.ReportBodies.CategoryTotal;
import com.sanigest.gateway.dtos.ReportBodies.MovementTotal;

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
    public static ReportBodies.IncomeStatement incomeStatement(IncomeStatementResponse r, CashFlowResponse flow) {
        requireKnown(flow);
        var income = lines(flow, l -> isOther(l) && l.getType() == MovementType.MOVEMENT_TYPE_INCOME);
        var expense = lines(flow, l -> isOther(l) && l.getType() == MovementType.MOVEMENT_TYPE_EXPENSE);
        return new ReportBodies.IncomeStatement(
            new ReportBodies.Range(r.getRange().getFrom(), r.getRange().getTo()), r.getSales(), r.getDiscounts(),
            r.getNetSales(), r.getCostOfSales(), r.getGrossProfit(),
            r.getExpensesList().stream().map(e -> new CategoryTotal(e.getCategory(), e.getTotal())).toList(),
            r.getTotalExpenses(), r.getOperatingProfit(), income, text(sum(income)), expense, text(sum(expense)),
            text(new BigDecimal(r.getOperatingProfit()).add(sum(income)).subtract(sum(expense))),
            new ReportBodies.Uncosted(r.getUncostedSales(), r.getUncostedProducts()));
    }

    public static ReportBodies.CashFlow cashFlow(CashFlowRequest request, CashFlowResponse flow) {
        requireKnown(flow);
        var operating = activity(flow, CashFlowActivity.CASH_FLOW_ACTIVITY_OPERATING);
        var investing = activity(flow, CashFlowActivity.CASH_FLOW_ACTIVITY_INVESTING);
        var financing = activity(flow, CashFlowActivity.CASH_FLOW_ACTIVITY_FINANCING);
        return new ReportBodies.CashFlow(new ReportBodies.Range(request.getFrom(), request.getTo()), operating,
            investing, financing, text(new BigDecimal(operating.net()).add(new BigDecimal(investing.net()))
                .add(new BigDecimal(financing.net()))),
            emptyToNull(flow.getOpeningBalance()), emptyToNull(flow.getClosingBalance()));
    }

    /** Paying the DGII is not an expense: the ITBIS and what was withheld belong to it, and the result is before taxes. */
    private static boolean isOther(CashFlowLine line) {
        return line.getManual() && line.getCategory() != MovementCategory.MOVEMENT_CATEGORY_TAX_PAYMENT
            && line.getActivity() == CashFlowActivity.CASH_FLOW_ACTIVITY_OPERATING;
    }

    private static ReportBodies.Activity activity(CashFlowResponse flow, CashFlowActivity activity) {
        var income = lines(flow, l -> l.getActivity() == activity && l.getType() == MovementType.MOVEMENT_TYPE_INCOME);
        var expense = lines(flow,
            l -> l.getActivity() == activity && l.getType() == MovementType.MOVEMENT_TYPE_EXPENSE);
        return new ReportBodies.Activity(income, expense, text(sum(income)), text(sum(expense)),
            text(sum(income).subtract(sum(expense))));
    }

    private static List<MovementTotal> lines(CashFlowResponse flow, Predicate<CashFlowLine> filter) {
        return flow.getLinesList().stream().filter(filter)
            .map(l -> new MovementTotal(MovementRestMapper.categoryName(l.getCategory()), l.getTotal())).toList();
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
        return lines.stream().map(l -> new BigDecimal(l.total())).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String text(BigDecimal value) {
        return value.setScale(2).toPlainString();
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
