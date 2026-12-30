package com.sanigest.purchasing.enums;

/**
 * Reason why the company withholds when paying a supplier. The ISR ones are a percentage of the services without ITBIS
 * and carry the 606's "Tipo de Retención en ISR" code; the ITBIS ones, a percentage of the ITBIS invoiced. The rates and
 * their validity are in {@code withholding_rates} (db/withholdings.sql).
 */
public enum WithholdingConcept {

    ISR_RENT("01"),
    ISR_FEES("02"),
    ISR_OTHER("03"),
    /** Technical services: the law presumes an income of 20 % of the payment; the stored rate is already the effective one. */
    ISR_TECHNICAL("04"),
    /** Natural person, informal supplier or one under the RST: all the ITBIS. */
    ITBIS_INDIVIDUAL(null),
    /** Professional services and equipment rental between companies (Norma 02-05). */
    ITBIS_PROFESSIONAL(null),
    /** Security and surveillance (Norma 07-09, which amends 02-05). */
    ITBIS_SECURITY(null);

    private final String code;

    WithholdingConcept(String code) {
        this.code = code;
    }

    /** The 606's code; {@code null} in the ITBIS ones. */
    public String code() {
        return code;
    }

    public boolean isIsr() {
        return code != null;
    }

    /** It comes from Norma 02-05 or its amendments: it does not apply to a company that invoiced with an e-CF (Norma 02-2026). */
    public boolean isExemptWithElectronicInvoice() {
        return this == ITBIS_PROFESSIONAL || this == ITBIS_SECURITY;
    }
}
