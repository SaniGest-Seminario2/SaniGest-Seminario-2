package com.sanigest.notification.enums;

/**
 * Modo de entrega de correos de Notification Service ({@code notification.mail.mode}).
 * <p>
 * En esta etapa solo existe {@link #CAPTURE}: todo correo va a un servidor SMTP de captura de desarrollo (Mailpit) y
 * nunca sale a Internet. Un valor desconocido (p. ej. {@code REAL}) hace fallar el arranque: habilitar un proveedor
 * externo exigirá añadir un modo nuevo de forma explícita, con su propia validación e infraestructura, no una variable
 * de entorno.
 */
public enum MailDeliveryMode {

    /** SMTP local de captura (Mailpit): sin autenticación, sin TLS y solo hacia hosts locales autorizados. */
    CAPTURE
}
