package com.sanigest.billing.enums;

/** Estado de una cotización. {@code EXPIRED} nunca se guarda: es una {@code OPEN} cuya validez terminó. */
public enum QuoteStatus {
    OPEN, EXPIRED, REJECTED, INVOICED
}
