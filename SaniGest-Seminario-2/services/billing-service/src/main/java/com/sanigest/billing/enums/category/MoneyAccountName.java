package com.sanigest.billing.enums.category;

import java.util.Arrays;
import java.util.Optional;

/**
 * Initial account that the company has not named: each reader sees its name in their language
 * ({@code texts/movements_*.properties}).
 */
public enum MoneyAccountName {
    GENERAL_CASH,
    PETTY_CASH,
    CARDS_RECEIVABLE;

    /** @param accountCode the one stored with the account; {@code null} in those the company created */
    public static Optional<MoneyAccountName> of(String accountCode) {
        return Arrays.stream(values()).filter(name -> name.name().equals(accountCode)).findFirst();
    }
}
