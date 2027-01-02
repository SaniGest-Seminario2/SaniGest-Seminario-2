package com.sanigest.billing.exceptions;

/**
 * Another transaction recorded the same idempotency key at the same time (unique index). The creation's
 * transaction was already rolled back; {@code InvoiceFacade} reads the winning invoice in a new transaction and
 * returns it.
 */
public class DuplicateIdempotencyKeyException extends RuntimeException {

    public DuplicateIdempotencyKeyException(Throwable cause) {
        super("Idempotency key already used in the company", cause);
    }
}
