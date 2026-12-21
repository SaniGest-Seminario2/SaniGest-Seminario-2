package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.PurchaseQuery;
import com.sanigest.purchasing.dtos.PurchaseTotals;

/** Fragmento con la agregación de los totales del listado (una sola consulta agrupada por tipo). */
public interface PurchaseTotalsRepository {

    /** Totales de los <b>registros</b> que cumplen {@code query}; los borradores nunca cuentan. */
    PurchaseTotals totals(PurchaseQuery query);
}
