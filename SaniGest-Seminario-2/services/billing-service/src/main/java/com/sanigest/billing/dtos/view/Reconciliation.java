package com.sanigest.billing.dtos.view;

import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.entity.StatementLine;
import com.sanigest.paging.PageResult;

import java.math.BigDecimal;
import java.util.List;

/** Reconciliation status of an account in a period. */
public record Reconciliation(PageResult<Line> lines, Summary summary) {

    /**
     * @param movements  the ones it is reconciled with; empty if it is pending
     * @param suggestion single match of a pending one; {@code null} if there is none
     */
    public record Line(StatementLine line, List<Movement> movements, Movement suggestion) {}

    /**
     * Of the whole period, without the status filter.
     *
     * @param statementNet money in minus money out according to the bank
     * @param movementsNet recorded money in minus money out
     */
    public record Summary(long lines, long pendingLines, long suggestedLines, long pendingMovements,
            BigDecimal statementNet, BigDecimal movementsNet) {

        public BigDecimal difference() {
            return statementNet.subtract(movementsNet);
        }
    }
}
