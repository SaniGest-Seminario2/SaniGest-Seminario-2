package com.sanigest.gateway.dtos.cash;

/** The shift's totals: {@code expectedCash = openingFloat + cash − cashChange + cashSales − cashRefunds}. */
public record CashSessionTotalsBody(String collected, String cash, String cashChange, String netCash,
        String otherMethods, String expectedCash, int count, String cashSales, String cashRefunds) {}
