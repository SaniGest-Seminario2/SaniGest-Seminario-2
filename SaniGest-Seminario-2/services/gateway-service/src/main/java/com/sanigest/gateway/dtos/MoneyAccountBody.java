package com.sanigest.gateway.dtos;

/** The company's money account. An inactive one accepts no new movements. */
public record MoneyAccountBody(String id, String name, String type, boolean active) {

    /** Account cited by a movement, with its current name. */
    public record Ref(String id, String name) {}
}
