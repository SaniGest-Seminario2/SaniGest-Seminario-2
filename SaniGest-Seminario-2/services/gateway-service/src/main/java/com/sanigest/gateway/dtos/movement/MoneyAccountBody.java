package com.sanigest.gateway.dtos.movement;

import com.sanigest.contract.billing.v1.MoneyAccountType;
import com.sanigest.gateway.openapi.AllowedValues;

/** The company's money account. An inactive one accepts no new movements. */
public record MoneyAccountBody(
    String id,
    String name,
    @AllowedValues(of = MoneyAccountType.class) String type,
    boolean active
) {

    /** Account cited by a movement, with its current name. */
    public record Ref(String id, String name) {}
}
