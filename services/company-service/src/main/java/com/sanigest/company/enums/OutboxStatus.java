package com.sanigest.company.enums;

/** Estado de publicación de un evento del outbox. Se persiste como texto. */
public enum OutboxStatus {
    /** Listo para publicarse cuando {@code nextAttemptAt} llegue. Estado inicial. */
    PENDING,
    /** Reclamado temporalmente por un publicador (lease hasta {@code lockedUntil}). */
    PROCESSING,
    /** Kafka confirmó la publicación. No implica que el correo se haya enviado. */
    PUBLISHED,
    /** Agotó los reintentos; requiere revisión o recuperación explícita. */
    FAILED
}
