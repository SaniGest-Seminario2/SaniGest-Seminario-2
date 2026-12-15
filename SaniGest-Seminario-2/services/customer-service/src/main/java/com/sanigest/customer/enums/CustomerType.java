package com.sanigest.customer.enums;

/** Naturaleza jurídica del cliente; determina qué documento fiscal admite. */
public enum CustomerType {
    /** Persona física: cédula o, si está inscrita en la DGII, RNC. */
    INDIVIDUAL,
    /** Persona jurídica: solo RNC. */
    LEGAL_ENTITY
}
