package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.MoneyAccountType;

import java.util.UUID;

/** Alta ({@code accountId} {@code null}, siempre activa) o edición de una cuenta de dinero. */
public record SaveMoneyAccountCommand(long companyId, UUID accountId, String name, MoneyAccountType type,
        boolean active) {}
