package com.sanigest.billing.enums.status;

/** Status of a quote. {@code EXPIRED} is never stored: it is an {@code OPEN} one whose validity ended. */
public enum QuoteStatus {
    OPEN, EXPIRED, REJECTED, INVOICED
}
