package com.sanigest.company.enums;

/**
 * Tipos de comprobante fiscal (NCF) que la empresa puede emitir. Solo los habilita: los rangos autorizados y sus
 * vencimientos se administran aparte. Se persisten por nombre, que coincide con el prefijo del NCF.
 */
public enum FiscalReceiptType {
    /** Crédito fiscal (exige RNC del cliente). */
    B01,
    /** Consumo. */
    B02,
    /** Nota de crédito. */
    B04,
    /** Régimen especial. */
    B14,
    /** Gubernamental. */
    B15
}
