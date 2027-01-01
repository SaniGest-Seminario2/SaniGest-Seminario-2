package com.sanigest.billing.dtos.summary;

import java.math.BigDecimal;
import java.util.UUID;

/** A customer's outstanding balance: the sum of their receivables. */
public record CustomerBalance(UUID customerId, BigDecimal outstanding) {}
