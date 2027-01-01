package com.sanigest.gateway.dtos.movement;

import com.sanigest.contract.billing.v1.MoneyAccountName;
import com.sanigest.contract.billing.v1.MoneyAccountType;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * The company's money account. An inactive one accepts no new movements. {@code name} is {@code null} in an initial one the
 * company has not named: {@code nameCode} says it, and each reader sees it in their language.
 */
public record MoneyAccountBody(
    String id,
    @Nullable String name,
    @AllowedValues(of = MoneyAccountName.class) @Nullable String nameCode,
    @AllowedValues(of = MoneyAccountType.class) String type,
    boolean active
) {

    /** Account cited by a movement, with its current name. */
    public record Ref(
        String id,
        @Nullable String name,
        @AllowedValues(of = MoneyAccountName.class) @Nullable String nameCode
    ) {}
}
