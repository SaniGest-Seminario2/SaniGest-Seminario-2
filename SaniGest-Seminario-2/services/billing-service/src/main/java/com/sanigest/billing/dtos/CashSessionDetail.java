package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.CashCollection;
import com.sanigest.billing.entity.CashSession;

import java.util.List;

/** Turno con sus cobros, sus ventas de contado y sus devoluciones en efectivo, del más reciente al más antiguo. */
public record CashSessionDetail(CashSession session, List<CashCollection> collections, List<Invoice> sales,
        List<CreditNote> refunds) {}
