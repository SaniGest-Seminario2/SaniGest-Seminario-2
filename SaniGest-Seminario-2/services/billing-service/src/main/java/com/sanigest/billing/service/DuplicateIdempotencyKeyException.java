package com.sanigest.billing.service;

/**
 * Another transaction recorded the same idempotency key at the same time (unique index). The creation's
 * transaction was already rolled back; {@link InvoiceFacade} reads the winning invoice in a new transaction and
 * returns it.
 */
class DuplicateIdempotencyKeyException extends RuntimeException {

    DuplicateIdempotencyKeyException(Throwable cause) {
        super("Clave de idempotencia ya usada en la empresa", cause);
    }
}
