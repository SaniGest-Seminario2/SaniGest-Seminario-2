package com.sanigest.notification.dtos;

import com.sanigest.notification.enums.MailDeliveryMode;

import java.time.Instant;
import java.util.Objects;

/**
 * El servidor SMTP <b>aceptó</b> el mensaje (respuesta 250 tras {@code DATA}). Solo eso: no afirma que el destinatario
 * lo recibiera, lo abriera, que llegara a un buzón real ni que la invitación se aceptara. En modo
 * {@link MailDeliveryMode#CAPTURE} significa que Mailpit capturó el mensaje.
 * <p>
 * Sin token, enlace, HTML, texto, destinatario, credenciales ni payload: apto para logs y para el futuro registro del
 * estado de la notificación.
 *
 * @param messageId  cabecera {@code Message-ID} enviada ({@code <uuid@dominio-del-remitente>}), sin datos de negocio
 * @param acceptedAt instante en que se recibió la aceptación
 * @param mode       modo de entrega con el que se envió
 */
public record EmailDeliveryResult(String messageId, Instant acceptedAt, MailDeliveryMode mode) {

    public EmailDeliveryResult {
        Objects.requireNonNull(messageId, "messageId");
        Objects.requireNonNull(acceptedAt, "acceptedAt");
        Objects.requireNonNull(mode, "mode");
    }
}
