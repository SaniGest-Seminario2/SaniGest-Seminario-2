package com.sanigest.billing.dtos.summary;

import java.util.UUID;

/** A customer's outstanding balance by aging. {@code customerName}: as shown on their documents. */
public record CustomerAging(UUID customerId, String customerName, AgingBalances balances) {}
