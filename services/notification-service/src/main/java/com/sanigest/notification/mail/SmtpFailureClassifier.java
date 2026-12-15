package com.sanigest.notification.mail;

import jakarta.mail.SendFailedException;

import java.lang.reflect.Method;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.MailSendException;
import com.sanigest.notification.enums.MailDeliveryFailure;
import com.sanigest.notification.exceptions.MailDeliveryException;

/**
 * Clasifica un fallo de {@code JavaMailSender.send} en un {@link MailDeliveryFailure}.
 * <p>
 * Se apoya en cómo {@code JavaMailSenderImpl} (Spring Framework 7) informa cada fase, verificado con servidores
 * SMTP reales en las pruebas:
 * <ul>
 *   <li><b>Conexión</b> (TCP, saludo, EHLO): {@code MailSendException(msg, causa, mensajes)} donde todos los mensajes
 *       fallidos apuntan a la <b>misma</b> causa. Nada se transmitió: {@code TIMEOUT} si hubo
 *       {@link SocketTimeoutException}; si no, {@code CONNECTION_FAILED}.</li>
 *   <li><b>Transacción</b> (MAIL FROM, RCPT TO, DATA): {@code MailSendException(mensajes)} con la excepción de cada
 *       mensaje. Con código de respuesta SMTP: 4xx temporal, 5xx permanente. Dirección rechazada sin código:
 *       permanente. Cualquier otro fallo (timeout o corte leyendo la respuesta final) es <b>desconocido</b>: el
 *       servidor pudo aceptar el mensaje antes de perderse la respuesta.</li>
 *   <li><b>Cierre tras enviar</b> (QUIT): {@code MailSendException(msg, causa)} sin mensajes fallidos. Se trata como
 *       desconocido: no se informa éxito si {@code send} lanzó una excepción.</li>
 * </ul>
 * El código SMTP se lee con el accesor público {@code getReturnCode()} de las excepciones de la implementación
 * (Angus Mail), sin depender de sus clases en compilación: el servicio solo usa la API de Jakarta Mail.
 */
final class SmtpFailureClassifier {

    record Classification(MailDeliveryFailure failure, Integer smtpReplyCode, String causeType) {

        MailDeliveryException toException() {
            return new MailDeliveryException(failure, smtpReplyCode, causeType);
        }
    }

    private static final int MAX_DEPTH = 16;

    private SmtpFailureClassifier() {}

    static Classification classify(Throwable error) {
        if (error instanceof MailAuthenticationException) {
            return of(MailDeliveryFailure.MAIL_AUTHENTICATION_FAILED, null, error);
        }
        if (error instanceof MailPreparationException || error instanceof MailParseException) {
            return of(MailDeliveryFailure.MAIL_PREPARATION_FAILED, null, error);
        }
        if (error instanceof MailSendException send) {
            Map<Object, Exception> failed = send.getFailedMessages();
            Throwable cause = send.getCause();
            if (cause != null && !failed.isEmpty() && failed.values().stream().allMatch(v -> v == cause)) {
                return connectionPhase(cause);
            }
            if (failed.isEmpty()) {
                return of(MailDeliveryFailure.MAIL_DELIVERY_UNKNOWN, null, cause != null ? cause : error);
            }
            return transactionPhase(failed.values().iterator().next());
        }
        return of(MailDeliveryFailure.MAIL_DELIVERY_UNKNOWN, null, error);
    }

    private static Classification connectionPhase(Throwable cause) {
        MailDeliveryFailure failure = contains(cause, SocketTimeoutException.class)
            ? MailDeliveryFailure.MAIL_CONNECTION_TIMEOUT
            : MailDeliveryFailure.MAIL_CONNECTION_FAILED;
        return of(failure, replyCode(cause), cause);
    }

    private static Classification transactionPhase(Throwable cause) {
        Integer code = replyCode(cause);
        if (code != null && code >= 400 && code < 500) {
            return of(MailDeliveryFailure.MAIL_TEMPORARY_REJECTION, code, cause);
        }
        if (code != null && code >= 500 && code < 600) {
            return of(MailDeliveryFailure.MAIL_PERMANENT_REJECTION, code, cause);
        }
        if (!contains(cause, SocketTimeoutException.class) && contains(cause, SendFailedException.class)) {
            return of(MailDeliveryFailure.MAIL_PERMANENT_REJECTION, null, cause);
        }
        return of(MailDeliveryFailure.MAIL_DELIVERY_UNKNOWN, code, cause);
    }

    private static Classification of(MailDeliveryFailure failure, Integer code, Throwable cause) {
        return new Classification(failure, code, rootCause(cause).getClass().getSimpleName());
    }

    /** Primer código de respuesta SMTP válido (100–599) en la cadena de causas. */
    static Integer replyCode(Throwable error) {
        for (Throwable t : chain(error)) {
            try {
                Method m = t.getClass().getMethod("getReturnCode");
                if (m.getReturnType() == int.class) {
                    int code = (int) m.invoke(t);
                    if (code >= 100 && code <= 599) {
                        return code;
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                // sin código en esta excepción
            }
        }
        return null;
    }

    private static boolean contains(Throwable error, Class<? extends Throwable> type) {
        return chain(error).stream().anyMatch(type::isInstance);
    }

    private static Throwable rootCause(Throwable error) {
        var all = chain(error);
        return all.isEmpty() ? error : all.get(all.size() - 1);
    }

    /** Cadena de causas (incluye {@code MessagingException.getNextException}), sin ciclos ni profundidad excesiva. */
    private static List<Throwable> chain(Throwable error) {
        var result = new ArrayList<Throwable>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable t = error;
        while (t != null && result.size() < MAX_DEPTH && seen.add(t)) {
            result.add(t);
            t = t.getCause();
        }
        return result;
    }
}
