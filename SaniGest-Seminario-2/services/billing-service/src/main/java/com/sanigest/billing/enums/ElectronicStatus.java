package com.sanigest.billing.enums;

/** Estado de una factura electrónica ante la DGII (docs/electronic-invoicing.md). */
public enum ElectronicStatus {
    /** Aún no enviada, o la DGII no respondió: se reintenta. */
    PENDING,
    /** Recibida: falta consultar el resultado. */
    IN_PROCESS,
    ACCEPTED,
    /** Válida, con observaciones que corregir en las próximas. */
    ACCEPTED_CONDITIONAL,
    /** Sin validez fiscal: se corrige y se reenvía con otro e-NCF. */
    REJECTED;

    public boolean isFinal() {
        return this != PENDING && this != IN_PROCESS;
    }

    public boolean isAccepted() {
        return this == ACCEPTED || this == ACCEPTED_CONDITIONAL;
    }
}
