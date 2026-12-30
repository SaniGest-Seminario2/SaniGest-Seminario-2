package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.ExpenseCategory;

import java.math.BigDecimal;

/** Expense: an amount without ITBIS and its rate. */
public record ExpenseCommand(ExpenseCategory category, String concept, BigDecimal amount, BigDecimal itbisRate) {}
