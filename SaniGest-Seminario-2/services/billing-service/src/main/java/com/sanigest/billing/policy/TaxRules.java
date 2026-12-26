package com.sanigest.billing.policy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Reglas de ITBIS de la DGII (República Dominicana) que aplica la facturación, en un solo lugar. */
public final class TaxRules {

    /** En %. Lo exento lleva tasa 0 y su propia marca: no es lo mismo que gravado al 0 % (exportaciones). */
    public static final List<BigDecimal> ITBIS_RATES =
        List.of(new BigDecimal("18"), new BigDecimal("16"), BigDecimal.ZERO);

    /** Días calendario desde la factura en que una nota de crédito aún devuelve el ITBIS. */
    public static final int CREDIT_NOTE_ITBIS_DAYS = 30;

    private TaxRules() {}

    public static boolean isItbisRate(BigDecimal rate) {
        return ITBIS_RATES.stream().anyMatch(r -> r.compareTo(rate) == 0);
    }

    /**
     * Pasados los 30 días, la nota restituye solo el precio, sin el ITBIS (Reglamento 293-11, arts. 8 y 28). Es el
     * {@code IndicadorNotaCredito} 1 del e-CF. Vale para devoluciones, descuentos y anulaciones.
     */
    public static boolean creditNoteExcludesItbis(LocalDate invoiceDate, LocalDate noteDate) {
        return noteDate.isAfter(invoiceDate.plusDays(CREDIT_NOTE_ITBIS_DAYS));
    }
}
