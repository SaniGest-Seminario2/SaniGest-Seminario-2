package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Saldo de partida de una cuenta: lo que había al empezar {@code date}. */
public record StartingBalanceCommand(long companyId, UUID accountId, BigDecimal amount, LocalDate date) {}
