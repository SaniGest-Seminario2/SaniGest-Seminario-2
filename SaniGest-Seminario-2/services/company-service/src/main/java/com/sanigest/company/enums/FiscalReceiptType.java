package com.sanigest.company.enums;

/**
 * Comprobantes fiscales (NCF) que la empresa emite en sus facturas. Solo los habilita: los rangos autorizados y sus
 * vencimientos se administran aparte. La nota de crédito no se elige: corrige cualquier factura. Se persisten por nombre, que coincide con el prefijo del NCF.
 */
public enum FiscalReceiptType {
    /** Crédito fiscal (exige RNC del cliente). */
    B01,
    /** Consumo. */
    B02,
    /** Regímenes especiales. */
    B14,
    /** Gubernamental. */
    B15
}
