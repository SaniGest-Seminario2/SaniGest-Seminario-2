package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.MoneyAccountType;

import java.util.UUID;

/** Creation ({@code accountId} {@code null}, always active) or edit of a money account. */
public record SaveMoneyAccountCommand(long companyId, UUID accountId, String name, MoneyAccountType type,
        boolean active) {}
