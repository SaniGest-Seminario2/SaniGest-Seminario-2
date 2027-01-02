package com.sanigest.billing.dtos.command;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Opening balance of an account: what there was at the start of {@code date}. */
public record StartingBalanceCommand(long companyId, UUID accountId, BigDecimal amount, LocalDate date) {}
