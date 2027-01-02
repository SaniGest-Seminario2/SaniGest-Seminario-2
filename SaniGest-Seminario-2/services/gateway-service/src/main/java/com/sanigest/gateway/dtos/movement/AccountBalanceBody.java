package com.sanigest.gateway.dtos.movement;

import com.sanigest.contract.billing.v1.MoneyAccountName;
import com.sanigest.contract.billing.v1.MoneyAccountType;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * Money account ({@link MoneyAccountBody}) with its opening balance and its balances in the queried period. The last four fields are
 * {@code null} when there is no data.
 */
public record AccountBalanceBody(
    String id,
    @Nullable String name,
    @AllowedValues(of = MoneyAccountName.class) @Nullable String nameCode,
    @AllowedValues(of = MoneyAccountType.class) String type,
    boolean active,
    @Nullable String startingBalance,
    @Nullable String startingDate,
    @Nullable String openingBalance,
    @Nullable String closingBalance
) {}
