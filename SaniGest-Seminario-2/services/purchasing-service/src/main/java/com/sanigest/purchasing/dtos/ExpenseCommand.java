package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.ExpenseCategory;

import java.math.BigDecimal;

/** Gasto: un importe sin ITBIS y su tasa. */
public record ExpenseCommand(ExpenseCategory category, String concept, BigDecimal amount, BigDecimal itbisRate) {}
