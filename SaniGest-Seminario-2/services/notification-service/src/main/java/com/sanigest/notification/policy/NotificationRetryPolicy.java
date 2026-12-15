package com.sanigest.notification.policy;

import com.sanigest.notification.config.NotificationDeliveryProperties;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.enums.RenderingFailure;
import com.sanigest.notification.enums.DecryptionFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import com.sanigest.notification.enums.MailDeliveryFailure;
import com.sanigest.notification.exceptions.MailDeliveryException;

/**
 * Clasifica los fallos de una entrega y decide qué hacer con la notificación. Reutiliza las clasificaciones existentes:
 * {@link MailDeliveryFailure.Disposition} (SMTP), {@link RenderingFailure} y {@link DecryptionFailure}.
 * <p>
 * <b>Backoff</b>: {@code base = min(maxBackoff, initialBackoff · 2^(attempts-1))} con <em>equal jitter</em>: el retardo
 * es uniforme en {@code [base/2, base]}, siempre positivo y nunca mayor que {@code maxBackoff}. Sin desbordamientos:
 * el factor se acota antes de multiplicar. Con la configuración inicial (5 intentos, 5 s, 5 min), antes del jitter:
 * 5 s, 10 s, 20 s, 40 s y, tras el quinto fallo, FAILED.
 * <p>
 * {@code attempts} cuenta <b>reclamaciones</b> (incluida la actual), no conexiones SMTP: una reclamación abandonada antes
 * de enviar también consume un intento, y un ciclo nunca lo incrementa dos veces.
 * <p>
 * El reintento nunca extiende la vigencia: si el próximo intento caería en o después de {@code expiresAt}, la decisión
 * es expirar ahora. Un resultado ambiguo nunca se convierte en EXPIRED ni FAILED: la expiración no oculta que el correo
 * pudo haberse enviado.
 */
@Component
public class NotificationRetryPolicy {

    /** Qué sabemos tras el fallo. */
    public enum Kind {
        /** No se envió y otro intento puede funcionar (Mailpit caído, 4xx, clave aún no disponible...). */
        RETRYABLE,
        /** No se envió y repetir no cambiará el resultado (destinatario, plantilla, payload, integridad...). */
        PERMANENT,
        /** El envío empezó y el servidor pudo aceptar el mensaje. */
        AMBIGUOUS,
        /** La invitación venció antes de enviarse. */
        EXPIRED,
        /** Decisión de configuración (envío deshabilitado): no se envió y no debe consumir intentos. */
        CONFIGURATION,
        /** La reclamación ya no es la vigente o la notificación cambió de estado: no se modifica nada. */
        STALE
    }

    /** Fase en que ocurrió un error no clasificado. */
    public enum Phase { BEFORE_DELIVERY, DURING_DELIVERY }

    /** Fallo clasificado; {@code code} es un código acotado, sin mensajes de excepción. */
    public record Classification(Kind kind, String code) {
        public Classification {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(code, "code");
        }
    }

    public sealed interface Decision permits Retry, Fail, Expire, Unknown, Discard {
        String code();
    }

    /** PROCESSING → PENDING en {@code nextAttemptAt}. {@code refundAttempt}: devolver el intento consumido. */
    public record Retry(Instant nextAttemptAt, Duration delay, String code, boolean refundAttempt) implements Decision {}

    /** PROCESSING → FAILED. */
    public record Fail(String code) implements Decision {}

    /** PROCESSING → EXPIRED (sin entrega externa ambigua). */
    public record Expire(String code) implements Decision {}

    /** PROCESSING → DELIVERY_UNKNOWN. */
    public record Unknown(String code) implements Decision {}

    /** Reclamación obsoleta: no se escribe nada. */
    public record Discard(String code) implements Decision {}

    public static final String MAX_ATTEMPTS_EXCEEDED = "MAX_ATTEMPTS_EXCEEDED";
    public static final String NOTIFICATION_EXPIRED = "NOTIFICATION_EXPIRED";
    public static final String EXPIRES_BEFORE_RETRY = "EXPIRES_BEFORE_RETRY";

    private final Duration initialBackoff;
    private final Duration maxBackoff;
    private final int maxAttempts;
    private final boolean retryAmbiguousDelivery;
    private final DoubleSupplier random;

    @Autowired
    public NotificationRetryPolicy(NotificationDeliveryProperties properties) {
        this(properties, () -> ThreadLocalRandom.current().nextDouble());
    }

    /** @param random valores en {@code [0, 1)}; las pruebas lo fijan para obtener resultados deterministas */
    public NotificationRetryPolicy(NotificationDeliveryProperties properties, DoubleSupplier random) {
        Objects.requireNonNull(properties, "properties");
        this.initialBackoff = properties.initialBackoff();
        this.maxBackoff = properties.maxBackoff();
        this.maxAttempts = properties.maxAttempts();
        this.retryAmbiguousDelivery = properties.retryAmbiguousDelivery();
        this.random = Objects.requireNonNull(random, "random");
    }

    public boolean canRetry(int attempts) {
        return attempts < maxAttempts;
    }

    /**
     * @param attempts  reclamaciones contadas, incluida la actual
     * @param error     fallo clasificado
     * @param now       instante de la decisión
     * @param expiresAt vigencia original, o {@code null}
     */
    public Decision decide(int attempts, Classification error, Instant now, Instant expiresAt) {
        Objects.requireNonNull(error, "error");
        Objects.requireNonNull(now, "now");
        return switch (error.kind()) {
            case STALE -> new Discard(error.code());
            case EXPIRED -> new Expire(error.code());
            case PERMANENT -> new Fail(error.code());
            case AMBIGUOUS -> retryAmbiguousDelivery && canRetry(attempts)
                && !expiresBefore(now.plus(backoff(attempts)), expiresAt)
                ? retry(attempts, error.code(), now, expiresAt, false)
                : new Unknown(error.code());
            case CONFIGURATION -> {
                Instant next = now.plus(maxBackoff);
                yield expiresBefore(next, expiresAt)
                    ? new Expire(EXPIRES_BEFORE_RETRY)
                    : new Retry(next, maxBackoff, error.code(), true);
            }
            case RETRYABLE -> canRetry(attempts)
                ? retry(attempts, error.code(), now, expiresAt, true)
                : new Fail(bounded(MAX_ATTEMPTS_EXCEEDED + ":" + error.code()));
        };
    }

    private Decision retry(int attempts, String code, Instant now, Instant expiresAt, boolean expireIfLate) {
        Duration delay = jitter(backoff(attempts));
        Instant next = now.plus(delay);
        if (expireIfLate && expiresBefore(next, expiresAt)) {
            // Programar un intento que ya no podría enviarse sería trabajo inútil.
            return new Expire(EXPIRES_BEFORE_RETRY);
        }
        return new Retry(next, delay, code, false);
    }

    private static boolean expiresBefore(Instant next, Instant expiresAt) {
        return expiresAt != null && !next.isBefore(expiresAt);
    }

    /** Espera exponencial sin jitter, acotada y sin desbordamiento. */
    public Duration backoff(int attempts) {
        if (attempts < 1) {
            throw new IllegalArgumentException("attempts debe ser al menos 1");
        }
        int exponent = attempts - 1;
        if (exponent >= 62) {
            return maxBackoff;
        }
        long factor = 1L << exponent;
        long initialMillis = initialBackoff.toMillis();
        long maxMillis = maxBackoff.toMillis();
        if (initialMillis > maxMillis / factor) {
            return maxBackoff;
        }
        return Duration.ofMillis(Math.min(maxMillis, initialMillis * factor));
    }

    /** Uniforme en {@code [base/2, base]}, mínimo 1 ms. */
    Duration jitter(Duration base) {
        long baseMillis = Math.max(1, base.toMillis());
        long half = baseMillis / 2;
        double r = Math.clamp(random.getAsDouble(), 0.0, 1.0);
        long delay = half + Math.round((baseMillis - half) * r);
        return Duration.ofMillis(Math.clamp(delay, 1, baseMillis));
    }

    /**
     * Clasifica un fallo. Las excepciones controladas del servicio conservan su clasificación; cualquier otra depende
     * de la fase: antes de iniciar SMTP es recuperable (nada salió del proceso); durante el envío es ambigua.
     */
    public Classification classify(Throwable error, Phase phase) {
        Objects.requireNonNull(error, "error");
        Objects.requireNonNull(phase, "phase");
        if (error instanceof MailDeliveryException mail) {
            return classifyMail(mail.failure());
        }
        if (error instanceof NotificationRenderingException rendering) {
            return classifyRendering(rendering);
        }
        if (error instanceof InvitationDecryptionException decryption) {
            return classifyDecryption(decryption.failure());
        }
        String name = error.getClass().getSimpleName().isEmpty() ? "Anonymous" : error.getClass().getSimpleName();
        return phase == Phase.BEFORE_DELIVERY
            ? new Classification(Kind.RETRYABLE, bounded("UNEXPECTED_ERROR:" + name))
            : new Classification(Kind.AMBIGUOUS, bounded("UNEXPECTED_DELIVERY_ERROR:" + name));
    }

    static Classification classifyMail(MailDeliveryFailure failure) {
        return switch (failure.disposition()) {
            case TRANSIENT -> new Classification(Kind.RETRYABLE, failure.name());
            case PERMANENT -> new Classification(Kind.PERMANENT, failure.name());
            case UNKNOWN -> new Classification(Kind.AMBIGUOUS, failure.name());
            // Envío deshabilitado: decisión de configuración, no fallo de la notificación. Un destino no autorizado o
            // credenciales rechazadas son configuración SMTP inválida: permanentes, nunca se prueba otro servidor.
            case CONFIGURATION -> failure == MailDeliveryFailure.MAIL_DISABLED
                ? new Classification(Kind.CONFIGURATION, failure.name())
                : new Classification(Kind.PERMANENT, failure.name());
        };
    }

    static Classification classifyRendering(NotificationRenderingException e) {
        return switch (e.failure()) {
            case NOTIFICATION_EXPIRED -> new Classification(Kind.EXPIRED, NOTIFICATION_EXPIRED);
            case NOTIFICATION_NOT_ELIGIBLE, NOTIFICATION_NOT_FOUND -> new Classification(Kind.STALE, e.failure().name());
            case INVITATION_DECRYPTION_FAILED -> new Classification(e.retryable() ? Kind.RETRYABLE : Kind.PERMANENT,
                e.decryptionFailure() == null ? e.failure().name()
                    : e.failure().name() + ":" + e.decryptionFailure().name());
            default -> new Classification(Kind.PERMANENT, e.failure().name());
        };
    }

    static Classification classifyDecryption(DecryptionFailure failure) {
        return switch (failure) {
            case INVITATION_EXPIRED -> new Classification(Kind.EXPIRED, NOTIFICATION_EXPIRED);
            case NOTIFICATION_NOT_ELIGIBLE, NOTIFICATION_NOT_FOUND -> new Classification(Kind.STALE, failure.name());
            default -> new Classification(failure.retryable() ? Kind.RETRYABLE : Kind.PERMANENT,
                RenderingFailure.INVITATION_DECRYPTION_FAILED.name() + ":" + failure.name());
        };
    }

    private static String bounded(String code) {
        return code.length() <= 100 ? code : code.substring(0, 100);
    }
}
