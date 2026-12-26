package com.sanigest.purchasing.enums;

/**
 * Motivo por el que la empresa retiene al pagar a un proveedor. Las de ISR son un porcentaje de los servicios sin ITBIS y
 * llevan el código "Tipo de Retención en ISR" del 606; las de ITBIS, un porcentaje del ITBIS facturado. Las tasas y su
 * vigencia están en {@code withholding_rates} (db/withholdings.sql).
 */
public enum WithholdingConcept {

    ISR_RENT("01"),
    ISR_FEES("02"),
    ISR_OTHER("03"),
    /** Servicios técnicos: la ley presume una renta del 20 % del pago; la tasa guardada ya es la efectiva. */
    ISR_TECHNICAL("04"),
    /** Persona física, proveedor informal o acogido al RST: todo el ITBIS. */
    ITBIS_INDIVIDUAL(null),
    /** Servicios profesionales y alquiler de equipos entre empresas (Norma 02-05). */
    ITBIS_PROFESSIONAL(null),
    /** Seguridad y vigilancia (Norma 07-09, que modifica la 02-05). */
    ITBIS_SECURITY(null);

    private final String code;

    WithholdingConcept(String code) {
        this.code = code;
    }

    /** Código del 606; {@code null} en las de ITBIS. */
    public String code() {
        return code;
    }

    public boolean isIsr() {
        return code != null;
    }

    /** Sale de la Norma 02-05 o sus modificaciones: no aplica a una empresa que facturó con e-CF (Norma 02-2026). */
    public boolean isExemptWithElectronicInvoice() {
        return this == ITBIS_PROFESSIONAL || this == ITBIS_SECURITY;
    }
}
