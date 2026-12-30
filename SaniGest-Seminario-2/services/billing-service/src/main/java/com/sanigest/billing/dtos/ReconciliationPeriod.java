package com.sanigest.billing.dtos;

import java.time.LocalDate;
import java.util.UUID;

/** A money account between two days, both inclusive. */
public record ReconciliationPeriod(long companyId, UUID accountId, LocalDate from, LocalDate to) {}
