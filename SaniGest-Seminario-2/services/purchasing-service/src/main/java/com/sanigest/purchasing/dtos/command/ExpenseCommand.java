package com.sanigest.purchasing.dtos.command;

import com.sanigest.purchasing.enums.category.ExpenseCategory;

import java.math.BigDecimal;

/** Expense: an amount without ITBIS and its rate. */
public record ExpenseCommand(ExpenseCategory category, String concept, BigDecimal amount, BigDecimal itbisRate) {}
