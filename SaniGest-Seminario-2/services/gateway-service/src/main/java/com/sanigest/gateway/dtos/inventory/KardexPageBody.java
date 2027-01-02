package com.sanigest.gateway.dtos.inventory;

import java.util.List;

/** Page of the Kardex, from oldest to most recent. {@code opening} and {@code closing} are the balances of the range, not of the page. */
public record KardexPageBody(List<KardexEntryBody> items, int page, int size, long totalElements, int totalPages,
        KardexBalanceBody opening, KardexBalanceBody closing) {}
