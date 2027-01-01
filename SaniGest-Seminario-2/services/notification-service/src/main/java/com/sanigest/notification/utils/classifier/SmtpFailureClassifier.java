package com.sanigest.notification.utils.classifier;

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
import com.sanigest.notification.enums.failure.MailDeliveryFailure;
import com.sanigest.notification.exceptions.MailDeliveryException;

/**
 * Classifies a failure of {@code JavaMailSender.send} into a {@link MailDeliveryFailure}.
 * <p>
 * It relies on how {@code JavaMailSenderImpl} (Spring Framework 7) reports each phase, verified with real SMTP
 * servers in the tests:
 * <ul>
 *   <li><b>Connection</b> (TCP, greeting, EHLO): {@code MailSendException(msg, cause, messages)} where all the failed
 *       messages point to the <b>same</b> cause. Nothing was transmitted: {@code TIMEOUT} if there was a
 *       {@link SocketTimeoutException}; otherwise, {@code CONNECTION_FAILED}.</li>
 *   <li><b>Transaction</b> (MAIL FROM, RCPT TO, DATA): {@code MailSendException(messages)} with each
 *       message's exception. With an SMTP response code: 4xx temporary, 5xx permanent. Address rejected without a
 *       code:
 *       permanent. Any other failure (timeout or dropped connection while reading the final response) is
 *       <b>unknown</b>: the
 *       server may have accepted the message before the response was lost.</li>
 *   <li><b>Close after sending</b> (QUIT): {@code MailSendException(msg, cause)} without failed messages. It is
 *   treated as
 *       unknown: success is not reported if {@code send} threw an exception.</li>
 * </ul>
 * The SMTP code is read with the public accessor {@code getReturnCode()} of the implementation's exceptions (Angus
 * Mail), without depending on its classes at compile time: the service only uses the Jakarta Mail API.
 */
public final class SmtpFailureClassifier {

    public record Classification(MailDeliveryFailure failure, Integer smtpReplyCode, String causeType) {

        public MailDeliveryException toException() {
            return new MailDeliveryException(failure, smtpReplyCode, causeType);
        }
    }

    private static final int MAX_DEPTH = 16;

    private SmtpFailureClassifier() {}

    public static Classification classify(Throwable error) {
        if (error instanceof MailAuthenticationException) {
            return of(MailDeliveryFailure.MAIL_AUTHENTICATION_FAILED, null, error);
        }
        if (error instanceof MailPreparationException || error instanceof MailParseException) {
            return of(MailDeliveryFailure.MAIL_PREPARATION_FAILED, null, error);
        }
        if (error instanceof MailSendException send) {
            Map<Object, Exception> failed = send.getFailedMessages();
            Throwable cause = send.getCause();
            if (cause != null && !failed.isEmpty() && failed.values().stream()
                .allMatch(exception -> exception == cause)) {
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
        MailDeliveryFailure failure = causedBy(cause, SocketTimeoutException.class)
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
        if (!causedBy(cause, SocketTimeoutException.class) && causedBy(cause, SendFailedException.class)) {
            return of(MailDeliveryFailure.MAIL_PERMANENT_REJECTION, null, cause);
        }
        return of(MailDeliveryFailure.MAIL_DELIVERY_UNKNOWN, code, cause);
    }

    private static Classification of(MailDeliveryFailure failure, Integer code, Throwable cause) {
        return new Classification(failure, code, rootCause(cause).getClass().getSimpleName());
    }

    /** First valid SMTP response code (100–599) in the chain of causes. */
    static Integer replyCode(Throwable error) {
        for (Throwable throwable : causeChain(error)) {
            try {
                Method method = throwable.getClass().getMethod("getReturnCode");
                if (method.getReturnType() == int.class) {
                    int code = (int) method.invoke(throwable);
                    if (code >= 100 && code <= 599) {
                        return code;
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException exception) {
                // no code in this exception
            }
        }
        return null;
    }

    private static boolean causedBy(Throwable error, Class<? extends Throwable> type) {
        return causeChain(error).stream().anyMatch(type::isInstance);
    }

    private static Throwable rootCause(Throwable error) {
        var all = causeChain(error);
        return all.isEmpty() ? error : all.get(all.size() - 1);
    }

    /** Chain of causes (it includes {@code MessagingException.getNextException}), without cycles or excessive depth. */
    private static List<Throwable> causeChain(Throwable error) {
        var result = new ArrayList<Throwable>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable throwable = error;
        while (throwable != null && result.size() < MAX_DEPTH && seen.add(throwable)) {
            result.add(throwable);
            throwable = throwable.getCause();
        }
        return result;
    }
}
