package com.sanigest.billing.dtos.report;

import com.sanigest.billing.dtos.summary.AccountBalance;
import com.sanigest.billing.enums.category.CashFlowActivity;
import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.billing.enums.type.MovementType;

import java.math.BigDecimal;
import java.util.List;

/** Cash flow of a period, without internal transfers or voided ones, and the balances per account of the same period. */
public record CashFlow(List<Line> lines, List<AccountBalance> balances) {

    /** {@code total} is unsigned: {@code type} gives the sign. {@code manual}: it does not come from an invoice or a purchase. */
    public record Line(CashFlowActivity activity, MovementType type, MovementCategory category, BigDecimal total,
            boolean manual) {}
}
