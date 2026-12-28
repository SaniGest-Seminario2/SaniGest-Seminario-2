package com.sanigest.catalog.enums;

/** Por qué se corrigen las existencias. */
public enum StockAdjustmentReason {
    /** Conteo físico: puede confirmar que no hay diferencias. */
    COUNT,
    /** Daño o vencimiento. */
    DAMAGE,
    /** Pérdida o robo. */
    LOSS,
    /** Corrección de un error de registro. */
    CORRECTION;

    /** Mercancía que ya no está: nunca suma existencias. */
    public boolean onlyDecreases() {
        return this == DAMAGE || this == LOSS;
    }
}
