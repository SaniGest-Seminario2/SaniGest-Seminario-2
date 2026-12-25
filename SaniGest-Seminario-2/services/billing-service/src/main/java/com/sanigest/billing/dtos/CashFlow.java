package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.CashFlowActivity;
import com.sanigest.billing.enums.MovementType;

import java.math.BigDecimal;
import java.util.List;

/** Flujo de efectivo de un período, sin transferencias internas ni anulados, y los saldos por cuenta del mismo período. */
public record CashFlow(List<Line> lines, List<AccountBalance> balances) {

    /** {@code total} va sin signo: lo da {@code type}. {@code manual}: no sale de una factura ni de una compra. */
    public record Line(CashFlowActivity activity, MovementType type, String category, BigDecimal total,
            boolean manual) {}
}
