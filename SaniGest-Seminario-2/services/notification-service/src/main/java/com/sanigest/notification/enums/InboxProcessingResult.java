package com.sanigest.notification.enums;

/**
 * Resultado de procesar un evento, solo tras una transacción confirmada. Un error transitorio no es un
 * resultado: se propaga como excepción y el offset no se confirma.
 */
public enum InboxProcessingResult {
    /** Evento nuevo: Inbox PROCESSED y efectos de negocio persistidos. */
    PROCESSED,
    /** Ya procesado con el mismo contenido: no se repiten efectos. */
    DUPLICATE,
    /** Rechazo permanente registrado (Inbox REJECTED y cuarentena). */
    REJECTED,
    /** Mismo eventId con contenido distinto: no se toca nada y se registra en cuarentena. */
    CONFLICT
}
