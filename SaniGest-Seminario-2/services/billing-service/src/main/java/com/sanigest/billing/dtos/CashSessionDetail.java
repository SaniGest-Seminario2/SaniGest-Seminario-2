package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.CashCollection;
import com.sanigest.billing.entity.CashSession;

import java.util.List;

/** Shift with its collections, its cash sales and its cash refunds, from most recent to oldest. */
public record CashSessionDetail(CashSession session, List<CashCollection> collections, List<Invoice> sales,
        List<CreditNote> refunds) {}
