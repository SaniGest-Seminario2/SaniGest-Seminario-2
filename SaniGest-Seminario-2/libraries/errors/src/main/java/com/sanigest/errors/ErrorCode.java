package com.sanigest.errors;

/**
 * Categorías de error compartidas entre servicios y fronteras de transporte. Cada nombre coincide con un
 * {@code io.grpc.Status.Code}. {@code RESOURCE_EXHAUSTED} se usa para límites de frecuencia (p. ej. la espera
 * mínima entre reenvíos de una invitación) y se traduce a HTTP 429.
 */
public enum ErrorCode {
    INVALID_ARGUMENT, UNAUTHENTICATED, PERMISSION_DENIED, NOT_FOUND,
    ALREADY_EXISTS, DEADLINE_EXCEEDED, UNAVAILABLE, INTERNAL, RESOURCE_EXHAUSTED
}
