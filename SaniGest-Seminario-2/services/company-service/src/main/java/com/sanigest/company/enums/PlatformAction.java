package com.sanigest.company.enums;

/** Lo que un dueño de SaniGest hizo en el panel de plataforma. Al añadir uno, ampliar el CHECK de {@code db/platform.sql}. */
public enum PlatformAction {
    SUMMARY_VIEWED,
    COMPANIES_VIEWED,
    /** Abrió la ficha de una empresa: lleva siempre empresa y motivo. */
    COMPANY_OPENED,
    PAYMENTS_VIEWED,
    ACCESSES_VIEWED,
    /** Dio o quitó el plan Pro sin costo: llevan empresa y motivo. */
    COMPLIMENTARY_GRANTED,
    COMPLIMENTARY_REVOKED,
    /** Cambios sobre una empresa: llevan empresa y motivo. */
    TRIAL_EXTENDED,
    COMPANY_SUSPENDED,
    COMPANY_REACTIVATED
}
