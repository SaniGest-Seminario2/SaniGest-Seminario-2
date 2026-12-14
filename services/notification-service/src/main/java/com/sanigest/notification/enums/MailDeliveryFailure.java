package com.sanigest.notification.enums;

/**
 * Motivo controlado por el que un correo no quedó aceptado por el servidor SMTP. Valores acotados: aptos como etiqueta
 * de métricas ({@code errorCategory}) y como futuro {@code last_error_code}.
 * <p>
 * {@link #disposition()} orienta al futuro worker; {@code EmailSender} nunca reintenta por sí mismo.
 */
public enum MailDeliveryFailure {

    /** {@code notification.mail.enabled=false}: no se abrió ninguna conexión. */
    MAIL_DISABLED(Disposition.CONFIGURATION),
    /** Destino SMTP no autorizado o configuración incoherente; rechazado antes de conectar. */
    INVALID_MAIL_CONFIGURATION(Disposition.CONFIGURATION),
    /** El servidor rechazó las credenciales (no aplica a Mailpit; previsto para proveedores futuros). */
    MAIL_AUTHENTICATION_FAILED(Disposition.CONFIGURATION),
    INVALID_RECIPIENT(Disposition.PERMANENT),
    INVALID_SUBJECT(Disposition.PERMANENT),
    INVALID_EMAIL_CONTENT(Disposition.PERMANENT),
    /** No se pudo construir el mensaje MIME. */
    MAIL_PREPARATION_FAILED(Disposition.PERMANENT),
    /** Conexión rechazada, host no resoluble, saludo SMTP rechazado o red caída antes de transmitir. */
    MAIL_CONNECTION_FAILED(Disposition.TRANSIENT),
    /** Tiempo agotado al conectar o esperando el saludo del servidor, antes de transmitir el mensaje. */
    MAIL_CONNECTION_TIMEOUT(Disposition.TRANSIENT),
    /** Respuesta SMTP 4xx (p. ej. 421, 450, 451, 452): el servidor no aceptó el mensaje por ahora. */
    MAIL_TEMPORARY_REJECTION(Disposition.TRANSIENT),
    /** Respuesta SMTP 5xx (p. ej. 550, 553, 554) o dirección rechazada sin código. */
    MAIL_PERMANENT_REJECTION(Disposition.PERMANENT),
    /**
     * Fallo después de empezar la transacción SMTP (timeout o corte leyendo la respuesta, cierre fallido tras enviar,
     * error inesperado): el servidor <b>pudo</b> haber aceptado el mensaje. Reintentar puede duplicar el correo.
     */
    MAIL_DELIVERY_UNKNOWN(Disposition.UNKNOWN);

    /** Qué sabemos del mensaje tras el fallo. */
    public enum Disposition {
        /** No se envió. Corregir la configuración; no es un fallo del destinatario ni del contenido. */
        CONFIGURATION,
        /** No se envió y repetir con los mismos datos no cambiará el resultado. */
        PERMANENT,
        /** No se aceptó; un intento posterior puede tener éxito. */
        TRANSIENT,
        /** Pudo haberse aceptado: un nuevo intento puede producir un correo duplicado. */
        UNKNOWN
    }

    private final Disposition disposition;

    MailDeliveryFailure(Disposition disposition) {
        this.disposition = disposition;
    }

    public Disposition disposition() {
        return disposition;
    }

    /** {@code true} solo si un intento posterior puede funcionar sin riesgo conocido de duplicado. */
    public boolean retryable() {
        return disposition == Disposition.TRANSIENT;
    }
}
