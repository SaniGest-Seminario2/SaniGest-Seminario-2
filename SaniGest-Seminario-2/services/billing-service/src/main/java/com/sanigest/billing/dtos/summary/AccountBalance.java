package com.sanigest.billing.dtos.summary;

import com.sanigest.billing.entity.MoneyAccount;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Balance of an account at the start and the end of a period. Both are {@code null} if it has no opening balance or if
 * that balance is later than the period. If it is only later than the first day, {@code opening} is the opening balance:
 * that way {@code closing - opening} is always the counted movements.
 */
public record AccountBalance(MoneyAccount account, BigDecimal opening, BigDecimal closing) {

    /** Sum of the accounts with a balance; {@code null} if none has one. */
    public static BigDecimal total(List<AccountBalance> balances, Function<AccountBalance, BigDecimal> value) {
        return balances.stream().map(value).filter(Objects::nonNull).reduce(BigDecimal::add).orElse(null);
    }
}
