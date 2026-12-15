package com.sanigest.notification.enums;

/**
 * Estado de entrega de una notificación. No es el estado del recurso de negocio: una invitación puede seguir
 * PENDING en Company Service aunque su correo esté SENT.
 * <ul>
 *   <li>{@link #PENDING}: registrada y disponible para procesarse desde {@code nextAttemptAt}.</li>
 *   <li>{@link #PROCESSING}: reclamada temporalmente por un worker (lease + claimId).</li>
 *   <li>{@link #SENT}: el servidor SMTP aceptó el mensaje (en desarrollo: Mailpit lo capturó). No implica entrega a un
 *       buzón real, lectura ni invitación aceptada.</li>
 *   <li>{@link #FAILED}: fallo permanente o reintentos agotados.</li>
 *   <li>{@link #CANCELLED}: cancelada antes de enviarse.</li>
 *   <li>{@link #EXPIRED}: perdió vigencia antes de enviarse (sin entrega externa ambigua).</li>
 *   <li>{@link #DELIVERY_UNKNOWN}: la operación SMTP empezó y no se sabe si el servidor aceptó el mensaje (respuesta
 *       perdida, proceso caído tras iniciar el envío, aceptación no registrada). <b>No</b> significa que el mensaje
 *       fallara. No se reintenta automáticamente con la política predeterminada para no duplicar correos.</li>
 * </ul>
 * SENT, FAILED, CANCELLED, EXPIRED y DELIVERY_UNKNOWN son terminales para el procesamiento automático; FAILED y
 * DELIVERY_UNKNOWN solo podrán recuperarse con una política futura, explícita y autorizada. DELIVERED, OPENED o BOUNCED
 * no existen porque ningún proveedor integrado permite verificarlos.
 */
public enum NotificationStatus {
    PENDING,
    PROCESSING,
    SENT,
    FAILED,
    CANCELLED,
    EXPIRED,
    DELIVERY_UNKNOWN;

    public boolean isTerminal() {
        return this == SENT || this == FAILED || this == CANCELLED || this == EXPIRED || this == DELIVERY_UNKNOWN;
    }
}
