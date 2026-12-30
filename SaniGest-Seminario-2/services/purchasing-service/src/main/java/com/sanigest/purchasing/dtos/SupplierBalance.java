package com.sanigest.purchasing.dtos;

import java.math.BigDecimal;
import java.util.UUID;

/** A supplier's outstanding balance: the sum of their payables. */
public record SupplierBalance(UUID supplierId, BigDecimal outstanding) {}
