package com.sanigest.catalog.enums;

/** Causa de un movimiento del historial de existencias. */
public enum StockMovementKind {
    /** Existencia inicial fijada en el alta. */
    INITIAL,
    /** Existencias que ya tenía el producto cuando se empezó a guardar el historial (db/stock-history.sql). */
    OPENING,
    /** Compra registrada con la mercancía recibida. */
    PURCHASE,
    /** Factura emitida. */
    SALES_INVOICE,
    /** Ajuste manual o conteo físico. */
    ADJUSTMENT
}
