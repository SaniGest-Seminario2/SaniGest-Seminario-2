package com.sanigest.customer.enums.type;

/** The customer's legal nature; it determines which fiscal document they can have. */
public enum CustomerType {
    /** Natural person: national ID or, if they are registered with the DGII, RNC. */
    INDIVIDUAL,
    /** Legal entity: RNC only. */
    LEGAL_ENTITY
}
