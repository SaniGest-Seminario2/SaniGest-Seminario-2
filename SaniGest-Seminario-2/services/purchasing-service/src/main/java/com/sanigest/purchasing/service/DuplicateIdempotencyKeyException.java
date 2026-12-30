package com.sanigest.purchasing.service;

/**
 * Another transaction recorded the same idempotency key at the same time (unique index). The creation's
 * transaction was already rolled back; {@link PurchaseFacade} reads the winning record in a new transaction and
 * returns it.
 */
class DuplicateIdempotencyKeyException extends RuntimeException {

    DuplicateIdempotencyKeyException(Throwable cause) {
        super("Clave de idempotencia ya usada en la empresa", cause);
    }
}
