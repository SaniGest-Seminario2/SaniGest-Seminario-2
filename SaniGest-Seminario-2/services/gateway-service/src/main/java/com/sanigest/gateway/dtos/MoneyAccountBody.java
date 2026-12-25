package com.sanigest.gateway.dtos;

/** Cuenta de dinero de la empresa. Una inactiva no admite movimientos nuevos. */
public record MoneyAccountBody(String id, String name, String type, boolean active) {

    /** Cuenta citada por un movimiento, con su nombre actual. */
    public record Ref(String id, String name) {}
}
