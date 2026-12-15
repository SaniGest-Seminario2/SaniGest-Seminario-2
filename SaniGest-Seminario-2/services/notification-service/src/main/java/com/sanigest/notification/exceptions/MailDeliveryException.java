package com.sanigest.notification.exceptions;

import java.util.Objects;
import java.util.OptionalInt;
import com.sanigest.notification.enums.MailDeliveryFailure;

/**
 * El correo no quedó aceptado por el servidor SMTP, o el resultado es desconocido. Uso interno: nunca se expone por
 * HTTP ni gRPC.
 * <p>
 * El mensaje es fijo por {@link MailDeliveryFailure}: no incluye destinatario, asunto, cuerpos, enlace, token, host
 * ni credenciales. <b>No se encadena la causa</b>: las excepciones de Jakarta Mail citan direcciones y respuestas del
 * servidor. Solo se conservan el código de respuesta SMTP (si lo hubo) y el tipo de la causa raíz
 * (p. ej. {@code SocketTimeoutException}) para diagnóstico. Sin traza de pila de los llamadores, como el resto de
 * excepciones controladas del servicio.
 */
public class MailDeliveryException extends RuntimeException {

    private final MailDeliveryFailure failure;
    private final Integer smtpReplyCode;
    private final String causeType;

    public MailDeliveryException(MailDeliveryFailure failure) {
        this(failure, null, null);
    }

    public MailDeliveryException(MailDeliveryFailure failure, Integer smtpReplyCode, String causeType) {
        super("No se pudo entregar el correo al servidor SMTP: " + Objects.requireNonNull(failure, "failure").name()
            + (smtpReplyCode == null ? "" : " (SMTP " + smtpReplyCode + ")"), null, false, false);
        this.failure = failure;
        this.smtpReplyCode = smtpReplyCode;
        this.causeType = causeType;
    }

    public MailDeliveryFailure failure() {
        return failure;
    }

    public MailDeliveryFailure.Disposition disposition() {
        return failure.disposition();
    }

    public boolean retryable() {
        return failure.retryable();
    }

    /** Código de respuesta SMTP (p. ej. 451, 550) cuando el servidor respondió con uno. */
    public OptionalInt smtpReplyCode() {
        return smtpReplyCode == null ? OptionalInt.empty() : OptionalInt.of(smtpReplyCode);
    }

    /** Nombre simple de la clase de la causa raíz, o {@code null}. Nunca su mensaje. */
    public String causeType() {
        return causeType;
    }
}
