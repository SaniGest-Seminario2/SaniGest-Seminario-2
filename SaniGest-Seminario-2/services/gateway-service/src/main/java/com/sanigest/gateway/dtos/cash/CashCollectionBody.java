package com.sanigest.gateway.dtos.cash;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/** Register collection ({@code RCJ-000001}). */
public record CashCollectionBody(String id, String number, String invoiceId, String invoiceNumber,
        String customerName, String received, String applied, String change, List<CashTenderBody> tenders,
        @Nullable String notes, Instant createdAt) {}
