package com.sanigest.billing.dtos;

import java.time.LocalDate;
import java.util.UUID;

/** Una cuenta de dinero entre dos días, ambos incluidos. */
public record ReconciliationPeriod(long companyId, UUID accountId, LocalDate from, LocalDate to) {}
