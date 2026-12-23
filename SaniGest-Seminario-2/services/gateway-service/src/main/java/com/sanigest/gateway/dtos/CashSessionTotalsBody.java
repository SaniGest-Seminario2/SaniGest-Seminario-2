package com.sanigest.gateway.dtos;

/** Totales del turno: {@code expectedCash = openingFloat + cash − cashChange}. */
public record CashSessionTotalsBody(String collected, String cash, String cashChange, String netCash,
        String otherMethods, String expectedCash, int count) {}
