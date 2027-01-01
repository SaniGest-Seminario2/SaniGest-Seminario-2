package com.sanigest.notification.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.notification.config.properties.NotificationDeliveryProperties;
import com.sanigest.notification.enums.failure.DecryptionFailure;
import com.sanigest.notification.enums.failure.MailDeliveryFailure;
import com.sanigest.notification.enums.failure.RenderingFailure;
import com.sanigest.notification.exceptions.MailDeliveryException;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.policy.NotificationRetryPolicy.Classification;
import com.sanigest.notification.policy.NotificationRetryPolicy.Discard;
import com.sanigest.notification.policy.NotificationRetryPolicy.Expire;
import com.sanigest.notification.policy.NotificationRetryPolicy.Fail;
import com.sanigest.notification.policy.NotificationRetryPolicy.Kind;
import com.sanigest.notification.policy.NotificationRetryPolicy.Phase;
import com.sanigest.notification.policy.NotificationRetryPolicy.Retry;
import com.sanigest.notification.policy.NotificationRetryPolicy.Unknown;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** §34: exponential backoff with jitter, attempt limits and decisions by classification. Without real waits. */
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

    /** r = 1.0 → delay = base (without reduction by jitter). */
    static NotificationRetryPolicy policy(double randomValue) {
        return new NotificationRetryPolicy(defaults(), () -> randomValue);
    }

    // 1-3
    @Test
    void firstSecondAndExponentialGrowthBeforeJitter() {
        var retryPolicy = policy(1.0);
        assertEquals(Duration.ofSeconds(5), retryPolicy.backoffDelay(1));
        assertEquals(Duration.ofSeconds(10), retryPolicy.backoffDelay(2));
        assertEquals(Duration.ofSeconds(20), retryPolicy.backoffDelay(3));
        assertEquals(Duration.ofSeconds(40), retryPolicy.backoffDelay(4));
        var first = assertInstanceOf(Retry.class, retryPolicy.decide(1, TRANSIENT, NOW, FAR));
        assertEquals(Duration.ofSeconds(5), first.delay());
        assertEquals(NOW.plusSeconds(5), first.nextAttemptAt());
        var second = assertInstanceOf(Retry.class, retryPolicy.decide(2, TRANSIENT, NOW, FAR));
        assertEquals(Duration.ofSeconds(10), second.delay());
        assertFalse(first.refundAttempt());
    }

    // 4
    @Test
    void backoffIsCappedAtMax() {
        var retryPolicy = new NotificationRetryPolicy(props(20, Duration.ofSeconds(5), Duration.ofMinutes(5), false),
            () -> 1.0);
        assertEquals(Duration.ofSeconds(160), retryPolicy.backoffDelay(6));
        assertEquals(Duration.ofMinutes(5), retryPolicy.backoffDelay(7));
        assertEquals(Duration.ofMinutes(5), retryPolicy.backoffDelay(19));
    }

    // 5
    @Test
    void jitterIsUniformBetweenHalfAndBase() {
        assertEquals(Duration.ofMillis(2500), policy(0.0).withJitter(Duration.ofSeconds(5)));
        assertEquals(Duration.ofMillis(3750), policy(0.5).withJitter(Duration.ofSeconds(5)));
        assertEquals(Duration.ofSeconds(5), policy(0.999999999).withJitter(Duration.ofSeconds(5)));
        assertEquals(Duration.ofMillis(2500), policy(-3).withJitter(Duration.ofSeconds(5)),
            "out-of-range values are clamped");
        assertEquals(Duration.ofMillis(1), policy(0).withJitter(Duration.ZERO), "always positive");
        var retry = assertInstanceOf(Retry.class, policy(0.0).decide(3, TRANSIENT, NOW, FAR));
        assertEquals(Duration.ofSeconds(10), retry.delay(), "base 20 s → [10 s, 20 s]");
    }

    // 6
    @Test
    void noOverflowForHugeAttemptsOrDurations() {
        var retryPolicy = new NotificationRetryPolicy(props(20, Duration.ofDays(3650), Duration.ofDays(3650), false),
            () -> 1.0);
        assertEquals(Duration.ofDays(3650), retryPolicy.backoffDelay(Integer.MAX_VALUE));
        assertEquals(Duration.ofDays(3650), retryPolicy.backoffDelay(63));
        assertEquals(Duration.ofDays(3650), retryPolicy.backoffDelay(2));
        assertTrue(retryPolicy.backoffDelay(40).compareTo(Duration.ZERO) > 0);
        assertThrows(IllegalArgumentException.class, () -> retryPolicy.backoffDelay(0));
    }

    // 7
    @Test
    void maxAttemptsTurnsARetryableFailureIntoFailed() {
        var retryPolicy = policy(1.0);
        assertInstanceOf(Retry.class, retryPolicy.decide(4, TRANSIENT, NOW, FAR));
        var fail = assertInstanceOf(Fail.class, retryPolicy.decide(5, TRANSIENT, NOW, FAR));
        assertEquals("MAX_ATTEMPTS_EXCEEDED:MAIL_CONNECTION_FAILED", fail.code());
        assertFalse(retryPolicy.canRetry(5));
        assertTrue(retryPolicy.canRetry(4));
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
        assertInstanceOf(Unknown.class, policy(1).decide(1, ambiguous, NOW, NOW.minusSeconds(1)), "expired: still unknown");
        assertInstanceOf(Unknown.class, policy(1).decide(5, ambiguous, NOW, FAR), "exhausted: not hidden as FAILED");

        var optIn = new NotificationRetryPolicy(props(5, Duration.ofSeconds(5), Duration.ofMinutes(5), true), () -> 1.0);
        var retry = assertInstanceOf(Retry.class, optIn.decide(1, ambiguous, NOW, FAR), "only with an explicit policy");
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
        var retryPolicy = policy(1.0);
        var expire = assertInstanceOf(Expire.class, retryPolicy.decide(1, TRANSIENT, NOW, NOW.plusSeconds(5)),
            "exactly at expiresAt");
        assertEquals(NotificationRetryPolicy.EXPIRES_BEFORE_RETRY, expire.code());
        assertInstanceOf(Expire.class, retryPolicy.decide(3, TRANSIENT, NOW, NOW.plusSeconds(19)));
        assertInstanceOf(Retry.class, retryPolicy.decide(1, TRANSIENT, NOW, NOW.plusSeconds(6)));
        assertInstanceOf(Retry.class, retryPolicy.decide(1, TRANSIENT, NOW, null), "no expiry");
    }

    // 12
    @Test
    void invalidConfigurationIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> props(0, Duration.ofSeconds(5), Duration.ofMinutes(5), false));
        assertThrows(IllegalArgumentException.class, () -> props(5, Duration.ZERO, Duration.ofMinutes(5), false));
        assertThrows(IllegalArgumentException.class, () -> props(5, Duration.ofSeconds(-1), Duration.ofMinutes(5), false));
        var exception = assertThrows(IllegalArgumentException.class,
            () -> props(5, Duration.ofMinutes(10), Duration.ofMinutes(5), false));
        assertTrue(exception.getMessage().contains("max-backoff"));
        assertThrows(NullPointerException.class, () -> new NotificationRetryPolicy(defaults(), null));
    }

    @Test
    void configurationDecisionRefundsTheAttemptAndNeverFails() {
        var retry = assertInstanceOf(Retry.class,
            policy(1).decide(5, new Classification(Kind.CONFIGURATION, "MAIL_DISABLED"), NOW, FAR));
        assertTrue(retry.refundAttempt(), "disabling sending does not use up attempts");
        assertEquals(NOW.plus(Duration.ofMinutes(5)), retry.nextAttemptAt());
        assertInstanceOf(Discard.class, policy(1).decide(1, new Classification(Kind.STALE, "X"), NOW, FAR));
    }

    @ParameterizedTest
    @EnumSource(MailDeliveryFailure.class)
    void smtpFailuresKeepTheirExistingClassification(MailDeliveryFailure failure) {
        Classification classification = policy(1).classify(new MailDeliveryException(failure), Phase.DURING_DELIVERY);
        assertEquals(failure.name(), classification.code());
        Kind expected = switch (failure) {
            case MAIL_CONNECTION_FAILED, MAIL_CONNECTION_TIMEOUT, MAIL_TEMPORARY_REJECTION -> Kind.RETRYABLE;
            case MAIL_DELIVERY_UNKNOWN -> Kind.AMBIGUOUS;
            case MAIL_DISABLED -> Kind.CONFIGURATION;
            default -> Kind.PERMANENT;
        };
        assertEquals(expected, classification.kind());
    }

    @Test
    void renderingAndDecryptionFailuresAreClassified() {
        var retryPolicy = policy(1);
        assertEquals(Kind.EXPIRED,
            retryPolicy.classify(new NotificationRenderingException(RenderingFailure.NOTIFICATION_EXPIRED),
            Phase.BEFORE_DELIVERY).kind());
        assertEquals(Kind.STALE,
            retryPolicy.classify(new NotificationRenderingException(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE),
            Phase.BEFORE_DELIVERY).kind());
        assertEquals(Kind.PERMANENT,
            retryPolicy.classify(new NotificationRenderingException(RenderingFailure.TEMPLATE_NOT_FOUND),
            Phase.BEFORE_DELIVERY).kind());
        var tag = retryPolicy.classify(new NotificationRenderingException(RenderingFailure.INVITATION_DECRYPTION_FAILED,
            false,
            DecryptionFailure.INVALID_AUTHENTICATION_TAG), Phase.BEFORE_DELIVERY);
        assertEquals(new Classification(Kind.PERMANENT, "INVITATION_DECRYPTION_FAILED:INVALID_AUTHENTICATION_TAG"), tag);
        var key = retryPolicy.classify(new NotificationRenderingException(RenderingFailure.INVITATION_DECRYPTION_FAILED,
            true,
            DecryptionFailure.KEY_PROVIDER_UNAVAILABLE), Phase.BEFORE_DELIVERY);
        assertEquals(Kind.RETRYABLE, key.kind());
    }

    @Test
    void unexpectedErrorsDependOnThePhase() {
        var retryPolicy = policy(1);
        var before = retryPolicy.classify(new IllegalStateException("token=secret"), Phase.BEFORE_DELIVERY);
        assertEquals(new Classification(Kind.RETRYABLE, "UNEXPECTED_ERROR:IllegalStateException"), before);
        var during = retryPolicy.classify(new IllegalStateException("token=secret"), Phase.DURING_DELIVERY);
        assertEquals(new Classification(Kind.AMBIGUOUS, "UNEXPECTED_DELIVERY_ERROR:IllegalStateException"), during);
        assertFalse(during.code().contains("secreto"), "never the exception's message");
        assertEquals(CLOCK.instant(), NOW);
    }
}
