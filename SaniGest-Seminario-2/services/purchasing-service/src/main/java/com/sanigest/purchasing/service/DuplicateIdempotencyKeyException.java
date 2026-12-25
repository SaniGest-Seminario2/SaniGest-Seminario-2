package com.sanigest.purchasing.service;

/**
 * Otra transacción registró la misma clave de idempotencia a la vez (índice único). La transacción del alta ya se
 * revirtió; {@link PurchaseFacade} lee el registro ganador en una transacción nueva y lo devuelve.
 */
class DuplicateIdempotencyKeyException extends RuntimeException {

    DuplicateIdempotencyKeyException(Throwable cause) {
        super("Clave de idempotencia ya usada en la empresa", cause);
    }
}
