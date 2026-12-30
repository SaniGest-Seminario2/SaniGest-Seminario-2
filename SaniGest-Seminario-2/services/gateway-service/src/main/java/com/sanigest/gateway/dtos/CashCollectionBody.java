package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/** Register collection ({@code RCJ-000001}). */
public record CashCollectionBody(String id, String number, String invoiceId, String invoiceNumber,
        String customerName, String received, String applied, String change, List<CashTenderBody> tenders,
        String notes, Instant createdAt) {}
