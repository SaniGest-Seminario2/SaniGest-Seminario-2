package com.sanigest.billing.enums.status;

/** Status of an electronic invoice with the DGII (docs/electronic-invoicing.md). */
public enum ElectronicStatus {
    /** Not sent yet, or the DGII did not answer: it is retried. */
    PENDING,
    /** Received: the result still has to be queried. */
    IN_PROCESS,
    ACCEPTED,
    /** Valid, with remarks to correct in the next ones. */
    ACCEPTED_CONDITIONAL,
    /** No fiscal validity: it is corrected and resent with another e-NCF. */
    REJECTED;

    public boolean isFinal() {
        return this != PENDING && this != IN_PROCESS;
    }

    public boolean isAccepted() {
        return this == ACCEPTED || this == ACCEPTED_CONDITIONAL;
    }
}
