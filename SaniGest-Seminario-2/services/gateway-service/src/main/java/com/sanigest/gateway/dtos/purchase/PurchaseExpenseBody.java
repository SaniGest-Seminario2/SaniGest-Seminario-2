package com.sanigest.gateway.dtos.purchase;

import com.sanigest.contract.purchasing.v1.ExpenseCategory;
import com.sanigest.gateway.openapi.AllowedValues;

/** An expense's block: amount without ITBIS, rate and the calculated amounts. */
public record PurchaseExpenseBody(
    @AllowedValues(of = ExpenseCategory.class) String category,
    String concept,
    String amount,
    String itbisRate,
    String itbis,
    String total
) {}
