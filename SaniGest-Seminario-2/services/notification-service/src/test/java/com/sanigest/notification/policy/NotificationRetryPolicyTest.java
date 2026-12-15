package com.sanigest.notification.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.notification.config.NotificationDeliveryProperties;
import com.sanigest.notification.policy.NotificationRetryPolicy.Classification;
import com.sanigest.notification.policy.NotificationRetryPolicy.Discard;
import com.sanigest.notification.policy.NotificationRetryPolicy.Expire;
import com.sanigest.notification.policy.NotificationRetryPolicy.Fail;
import com.sanigest.notification.policy.NotificationRetryPolicy.Kind;
import com.sanigest.notification.policy.NotificationRetryPolicy.Phase;
import com.sanigest.notification.policy.NotificationRetryPolicy.Retry;
import com.sanigest.notification.policy.NotificationRetryPolicy.Unknown;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.enums.RenderingFailure;
import com.sanigest.notification.enums.DecryptionFailure;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import com.sanigest.notification.enums.MailDeliveryFailure;
import com.sanigest.notification.exceptions.MailDeliveryException;

/** §34: backoff exponencial con jitter, límites de intentos y decisiones por clasificación. Sin esperas reales. */
class NotificationRetryPolicyTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-14T15:00:00Z"), ZoneOffset.UTC);
    static final Instant NOW = CLOCK.instant();
    static final Instant FAR = NOW.plus(Duration.ofDays(2));
    static final Classification TRANSIENT = new Classification(Kind.RETRYABLE, "MAIL_CONNECTION_FAILED");

    static NotificationDeliveryProperties props(int maxAttempts, Duration initial, Duration max, boolean retryAmbiguous) {
        return new NotificationDeliveryProperties(true, Duration.ofSeconds(2), 20, 3, Duration.ofMinutes(2), maxAttempts,
            initial, max, retryAmbiguous, Duration.ofSeconds(15), true, Duration.ofMinutes(5), 100);
    }

    static NotificationDeliveryProperties defaults() {
        return props(5, Duration.ofSeconds(5), Duration.ofMinutes(5), false);
    }

    /** r = 1.0 → retardo = base (sin reducción por jitter). */
    static NotificationRetryPolicy policy(double r) {
        return new NotificationRetryPolicy(defaults(), () -> r);
    }

    // 1-3
    @Test
    void firstSecondAndExponentialGrowthBeforeJitter() {
        var p = policy(1.0);
        assertEquals(Duration.ofSeconds(5), p.backoff(1));
        assertEquals(Duration.ofSeconds(10), p.backoff(2));
        assertEquals(Duration.ofSeconds(20), p.backoff(3));
        assertEquals(Duration.ofSeconds(40), p.backoff(4));
        var first = assertInstanceOf(Retry.class, p.decide(1, TRANSIENT, NOW, FAR));
        assertEquals(Duration.ofSeconds(5), first.delay());
        assertEquals(NOW.plusSeconds(5), first.nextAttemptAt());
        var second = assertInstanceOf(Retry.class, p.decide(2, TRANSIENT, NOW, FAR));
        assertEquals(Duration.ofSeconds(10), second.delay());
        assertFalse(first.refundAttempt());
    }

    // 4
    @Test
    void backoffIsCappedAtMax() {
        var p = new NotificationRetryPolicy(props(20, Duration.ofSeconds(5), Duration.ofMinutes(5), false), () -> 1.0);
        assertEquals(Duration.ofSeconds(160), p.backoff(6));
        assertEquals(Duration.ofMinutes(5), p.backoff(7));
        assertEquals(Duration.ofMinutes(5), p.backoff(19));
    }

    // 5
    @Test
    void jitterIsUniformBetweenHalfAndBase() {
        assertEquals(Duration.ofMillis(2500), policy(0.0).jitter(Duration.ofSeconds(5)));
        assertEquals(Duration.ofMillis(3750), policy(0.5).jitter(Duration.ofSeconds(5)));
        assertEquals(Duration.ofSeconds(5), policy(0.999999999).jitter(Duration.ofSeconds(5)));
        assertEquals(Duration.ofMillis(2500), policy(-3).jitter(Duration.ofSeconds(5)), "valores fuera de rango se acotan");
        assertEquals(Duration.ofMillis(1), policy(0).jitter(Duration.ZERO), "siempre positivo");
        var retry = assertInstanceOf(Retry.class, policy(0.0).decide(3, TRANSIENT, NOW, FAR));
        assertEquals(Duration.ofSeconds(10), retry.delay(), "base 20 s → [10 s, 20 s]");
    }

    // 6
    @Test
    void noOverflowForHugeAttemptsOrDurations() {
        var p = new NotificationRetryPolicy(props(20, Duration.ofDays(3650), Duration.ofDays(3650), false), () -> 1.0);
        assertEquals(Duration.ofDays(3650), p.backoff(Integer.MAX_VALUE));
        assertEquals(Duration.ofDays(3650), p.backoff(63));
        assertEquals(Duration.ofDays(3650), p.backoff(2));
        assertTrue(p.backoff(40).compareTo(Duration.ZERO) > 0);
        assertThrows(IllegalArgumentException.class, () -> p.backoff(0));
    }

    // 7
    @Test
    void maxAttemptsTurnsARetryableFailureIntoFailed() {
        var p = policy(1.0);
        assertInstanceOf(Retry.class, p.decide(4, TRANSIENT, NOW, FAR));
        var fail = assertInstanceOf(Fail.class, p.decide(5, TRANSIENT, NOW, FAR));
        assertEquals("MAX_ATTEMPTS_EXCEEDED:MAIL_CONNECTION_FAILED", fail.code());
        assertFalse(p.canRetry(5));
        assertTrue(p.canRetry(4));
    }

    // 8
    @Test
    void permanentFailureFailsImmediately() {
        var fail = assertInstanceOf(Fail.class,
            policy(1).decide(1, new Classification(Kind.PERMANENT, "INVALID_RECIPIENT"), NOW, FAR));
        assertEquals("INVALID_RECIPIENT", fail.code());
    }

    // 9
    @Test
    void ambiguousResultIsNotRetriedByDefaultNorHiddenByExpiration() {
        var ambiguous = new Classification(Kind.AMBIGUOUS, "MAIL_DELIVERY_UNKNOWN");
        assertInstanceOf(Unknown.class, policy(1).decide(1, ambiguous, NOW, FAR));
        assertInstanceOf(Unknown.class, policy(1).decide(1, ambiguous, NOW, NOW.minusSeconds(1)), "vencida: sigue desconocida");
        assertInstanceOf(Unknown.class, policy(1).decide(5, ambiguous, NOW, FAR), "agotada: no se oculta como FAILED");

        var optIn = new NotificationRetryPolicy(props(5, Duration.ofSeconds(5), Duration.ofMinutes(5), true), () -> 1.0);
        var retry = assertInstanceOf(Retry.class, optIn.decide(1, ambiguous, NOW, FAR), "solo con política explícita");
        assertEquals("MAIL_DELIVERY_UNKNOWN", retry.code());
        assertInstanceOf(Unknown.class, optIn.decide(5, ambiguous, NOW, FAR));
        assertInstanceOf(Unknown.class, optIn.decide(1, ambiguous, NOW, NOW.plusSeconds(3)));
    }

    // 10
    @Test
    void expiredNotificationExpires() {
        var expire = assertInstanceOf(Expire.class, policy(1).decide(1,
            new Classification(Kind.EXPIRED, NotificationRetryPolicy.NOTIFICATION_EXPIRED), NOW, NOW.minusSeconds(1)));
        assertEquals(NotificationRetryPolicy.NOTIFICATION_EXPIRED, expire.code());
    }

    // 11
    @Test
    void retryThatWouldHappenAtOrAfterExpirationExpiresNow() {
        var p = policy(1.0);
        var expire = assertInstanceOf(Expire.class, p.decide(1, TRANSIENT, NOW, NOW.plusSeconds(5)), "exactamente en expiresAt");
        assertEquals(NotificationRetryPolicy.EXPIRES_BEFORE_RETRY, expire.code());
        assertInstanceOf(Expire.class, p.decide(3, TRANSIENT, NOW, NOW.plusSeconds(19)));
        assertInstanceOf(Retry.class, p.decide(1, TRANSIENT, NOW, NOW.plusSeconds(6)));
        assertInstanceOf(Retry.class, p.decide(1, TRANSIENT, NOW, null), "sin expiración");
    }

    // 12
    @Test
    void invalidConfigurationIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> props(0, Duration.ofSeconds(5), Duration.ofMinutes(5), false));
        assertThrows(IllegalArgumentException.class, () -> props(5, Duration.ZERO, Duration.ofMinutes(5), false));
        assertThrows(IllegalArgumentException.class, () -> props(5, Duration.ofSeconds(-1), Duration.ofMinutes(5), false));
        var e = assertThrows(IllegalArgumentException.class,
            () -> props(5, Duration.ofMinutes(10), Duration.ofMinutes(5), false));
        assertTrue(e.getMessage().contains("max-backoff"));
        assertThrows(NullPointerException.class, () -> new NotificationRetryPolicy(defaults(), null));
    }

    @Test
    void configurationDecisionRefundsTheAttemptAndNeverFails() {
        var retry = assertInstanceOf(Retry.class,
            policy(1).decide(5, new Classification(Kind.CONFIGURATION, "MAIL_DISABLED"), NOW, FAR));
        assertTrue(retry.refundAttempt(), "deshabilitar el envío no consume intentos");
        assertEquals(NOW.plus(Duration.ofMinutes(5)), retry.nextAttemptAt());
        assertInstanceOf(Discard.class, policy(1).decide(1, new Classification(Kind.STALE, "X"), NOW, FAR));
    }

    @ParameterizedTest
    @EnumSource(MailDeliveryFailure.class)
    void smtpFailuresKeepTheirExistingClassification(MailDeliveryFailure failure) {
        Classification c = policy(1).classify(new MailDeliveryException(failure), Phase.DURING_DELIVERY);
        assertEquals(failure.name(), c.code());
        Kind expected = switch (failure) {
            case MAIL_CONNECTION_FAILED, MAIL_CONNECTION_TIMEOUT, MAIL_TEMPORARY_REJECTION -> Kind.RETRYABLE;
            case MAIL_DELIVERY_UNKNOWN -> Kind.AMBIGUOUS;
            case MAIL_DISABLED -> Kind.CONFIGURATION;
            default -> Kind.PERMANENT;
        };
        assertEquals(expected, c.kind());
    }

    @Test
    void renderingAndDecryptionFailuresAreClassified() {
        var p = policy(1);
        assertEquals(Kind.EXPIRED, p.classify(new NotificationRenderingException(RenderingFailure.NOTIFICATION_EXPIRED),
            Phase.BEFORE_DELIVERY).kind());
        assertEquals(Kind.STALE, p.classify(new NotificationRenderingException(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE),
            Phase.BEFORE_DELIVERY).kind());
        assertEquals(Kind.PERMANENT, p.classify(new NotificationRenderingException(RenderingFailure.TEMPLATE_NOT_FOUND),
            Phase.BEFORE_DELIVERY).kind());
        var tag = p.classify(new NotificationRenderingException(RenderingFailure.INVITATION_DECRYPTION_FAILED, false,
            DecryptionFailure.INVALID_AUTHENTICATION_TAG), Phase.BEFORE_DELIVERY);
        assertEquals(new Classification(Kind.PERMANENT, "INVITATION_DECRYPTION_FAILED:INVALID_AUTHENTICATION_TAG"), tag);
        var key = p.classify(new NotificationRenderingException(RenderingFailure.INVITATION_DECRYPTION_FAILED, true,
            DecryptionFailure.KEY_PROVIDER_UNAVAILABLE), Phase.BEFORE_DELIVERY);
        assertEquals(Kind.RETRYABLE, key.kind());
    }

    @Test
    void unexpectedErrorsDependOnThePhase() {
        var p = policy(1);
        var before = p.classify(new IllegalStateException("token=secreto"), Phase.BEFORE_DELIVERY);
        assertEquals(new Classification(Kind.RETRYABLE, "UNEXPECTED_ERROR:IllegalStateException"), before);
        var during = p.classify(new IllegalStateException("token=secreto"), Phase.DURING_DELIVERY);
        assertEquals(new Classification(Kind.AMBIGUOUS, "UNEXPECTED_DELIVERY_ERROR:IllegalStateException"), during);
        assertFalse(during.code().contains("secreto"), "nunca el mensaje de la excepción");
        assertEquals(CLOCK.instant(), NOW);
    }
}
