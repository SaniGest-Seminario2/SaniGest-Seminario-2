package com.sanigest.notification.enums;

/**
 * Estado de un evento en el Inbox. Se persiste como texto.
 * <ul>
 *   <li>{@link #RECEIVED}: registrado dentro de la transacción de procesamiento. Pasa a PROCESSED en la misma
 *       transacción, así que no es visible tras un commit; si la transacción se revierte, no queda fila.</li>
 *   <li>{@link #PROCESSED}: efectos de negocio persistidos (la notificación existe). No implica envío.</li>
 *   <li>{@link #REJECTED}: evento identificable rechazado de forma definitiva (contrato inválido). Nunca se usa
 *       para errores transitorios.</li>
 * </ul>
 */
public enum InboxStatus {
    RECEIVED,
    PROCESSED,
    REJECTED
}
