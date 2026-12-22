package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.InvoiceQuery;
import com.sanigest.billing.dtos.InvoiceTotals;

/** Fragmento con la agregación de los totales del listado (una sola consulta). */
public interface InvoiceTotalsRepository {

    /** Totales de las facturas <b>emitidas</b> que cumplen {@code query}; los borradores nunca cuentan. */
    InvoiceTotals totals(InvoiceQuery query);
}
