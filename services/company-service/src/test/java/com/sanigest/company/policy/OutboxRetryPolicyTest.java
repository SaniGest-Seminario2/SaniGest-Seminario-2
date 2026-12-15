package com.sanigest.company.policy;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import com.sanigest.company.policy.OutboxRetryPolicy.Classification;
import com.sanigest.company.policy.OutboxRetryPolicy.Fail;
import com.sanigest.company.policy.OutboxRetryPolicy.Kind;
import com.sanigest.company.policy.OutboxRetryPolicy.Retry;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.NetworkException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SaslAuthenticationException;
import org.apache.kafka.common.errors.TopicAuthorizationException;
import org.junit.jupiter.api.Test;
import com.sanigest.company.config.OutboxPublisherProperties;

class OutboxRetryPolicyTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"), ZoneOffset.UTC);
    static final Classification TRANSIENT = new Classification(Kind.RETRYABLE, "KAFKA_RETRIABLE:NetworkException");

    static OutboxPublisherProperties props(int maxAttempts, Duration initial, Duration max) {
        return new OutboxPublisherProperties(true, Duration.ofSeconds(2), 50, 5, Duration.ofMinutes(2),
            Duration.ofSeconds(15), maxAttempts, initial, max, Duration.ofSeconds(5));
    }

    /** random = 1.0 → sin reducción por jitter: el retardo es exactamente la base. */
    private final OutboxRetryPolicy noJitter =
        new OutboxRetryPolicy(props(10, Duration.ofSeconds(5), Duration.ofMinutes(30)), () -> 1.0);

    @Test
    void firstRetryUsesInitialBackoff() {
        Retry retry = assertInstanceOf(Retry.class, noJitter.decide(1, TRANSIENT, CLOCK.instant()));
        assertEquals(Duration.ofSeconds(5), retry.delay());
        assertEquals(CLOCK.instant().plusSeconds(5), retry.nextAttemptAt());
        assertEquals(TRANSIENT.code(), retry.code());
    }

    @Test
    void secondRetryDoubles() {
        Retry retry = assertInstanceOf(Retry.class, noJitter.decide(2, TRANSIENT, CLOCK.instant()));
        assertEquals(Duration.ofSeconds(10), retry.delay());
    }

    @Test
    void backoffGrowsExponentially() {
        long[] expected = {5, 10, 20, 40, 80, 160};
        for (int attempt = 1; attempt <= expected.length; attempt++) {
            assertEquals(Duration.ofSeconds(expected[attempt - 1]), noJitter.backoff(attempt), "intento " + attempt);
        }
    }

    @Test
    void backoffIsCappedAtMaximum() {
        assertEquals(Duration.ofMinutes(30), noJitter.backoff(10)); // 5s · 512 = 42m40s > 30m
        assertEquals(Duration.ofMinutes(30), noJitter.backoff(20));
    }

    @Test
    void jitterStaysWithinHalfAndFullBase() {
        var lowest = new OutboxRetryPolicy(props(10, Duration.ofSeconds(5), Duration.ofMinutes(30)), () -> 0.0);
        var middle = new OutboxRetryPolicy(props(10, Duration.ofSeconds(5), Duration.ofMinutes(30)), () -> 0.5);
        var outOfRange = new OutboxRetryPolicy(props(10, Duration.ofSeconds(5), Duration.ofMinutes(30)), () -> 7.0);

        assertEquals(Duration.ofSeconds(20), ((Retry) lowest.decide(4, TRANSIENT, CLOCK.instant())).delay());
        assertEquals(Duration.ofSeconds(30), ((Retry) middle.decide(4, TRANSIENT, CLOCK.instant())).delay());
        assertEquals(Duration.ofSeconds(40), ((Retry) outOfRange.decide(4, TRANSIENT, CLOCK.instant())).delay());
        for (int attempt = 1; attempt < 10; attempt++) {
            Duration delay = ((Retry) middle.decide(attempt, TRANSIENT, CLOCK.instant())).delay();
            assertTrue(delay.isPositive());
            assertTrue(delay.compareTo(Duration.ofMinutes(30)) <= 0);
        }
    }

    @Test
    void hugeAttemptCountsDoNotOverflow() {
        var policy = new OutboxRetryPolicy(props(100, Duration.ofDays(1), Duration.ofDays(3650)), () -> 1.0);
        for (int attempt : new int[] {30, 61, 62, 63, 64, 99, Integer.MAX_VALUE}) {
            Duration delay = policy.backoff(attempt);
            assertTrue(delay.isPositive(), "intento " + attempt);
            assertEquals(Duration.ofDays(3650), delay);
        }
        assertThrows(IllegalArgumentException.class, () -> policy.backoff(0));
    }

    @Test
    void exhaustedAttemptsFail() {
        assertTrue(noJitter.canRetry(9));
        assertFalse(noJitter.canRetry(10));
        Fail fail = assertInstanceOf(Fail.class, noJitter.decide(10, TRANSIENT, CLOCK.instant()));
        assertEquals("MAX_ATTEMPTS_EXCEEDED last=KAFKA_RETRIABLE:NetworkException", fail.code());
    }

    @Test
    void permanentErrorsFailImmediately() {
        for (Throwable error : new Throwable[] {
            new InvalidTopicException("topic inválido"), new RecordTooLargeException("grande"),
            new IllegalArgumentException("payload con persona@example.com"),
            new org.apache.kafka.common.errors.SerializationException("x")}) {
            Classification c = noJitter.classify(new ExecutionException(error));
            assertEquals(Kind.PERMANENT, c.kind(), error.getClass().getSimpleName());
            assertInstanceOf(Fail.class, noJitter.decide(1, c, CLOCK.instant()));
            assertFalse(c.code().contains("example.com"), "nunca el mensaje de la excepción");
        }
    }

    @Test
    void classifiesTransientAndOperationalErrors() {
        assertEquals(new Classification(Kind.RETRYABLE, "PUBLISH_TIMEOUT"), noJitter.classify(new TimeoutException()));
        assertEquals(new Classification(Kind.RETRYABLE, "KAFKA_RETRIABLE:NetworkException"),
            noJitter.classify(new CompletionException(new NetworkException("red"))));
        assertEquals(new Classification(Kind.RETRYABLE, "KAFKA_RETRIABLE:TimeoutException"),
            noJitter.classify(new ExecutionException(new org.apache.kafka.common.errors.TimeoutException("sin metadatos"))));
        assertEquals(Kind.OPERATIONAL, noJitter.classify(new TopicAuthorizationException("acl")).kind());
        assertEquals(Kind.OPERATIONAL, noJitter.classify(new SaslAuthenticationException("sasl")).kind());
        assertEquals(Kind.OPERATIONAL, noJitter.classify(new KafkaException("otro")).kind());
        assertEquals(new Classification(Kind.RETRYABLE, "UNEXPECTED:IllegalStateException"),
            noJitter.classify(new IllegalStateException("x")));
    }

    @Test
    void operationalErrorsRetryWithMaximumBackoffAndStayBounded() {
        Classification authz = noJitter.classify(new TopicAuthorizationException("acl"));
        Retry retry = assertInstanceOf(Retry.class, noJitter.decide(1, authz, CLOCK.instant()));
        assertEquals(Duration.ofMinutes(30), retry.delay());
        assertInstanceOf(Fail.class, noJitter.decide(10, authz, CLOCK.instant()));
    }

    @Test
    void invalidConfigurationIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> props(0, Duration.ofSeconds(5), Duration.ofMinutes(1)));
        assertThrows(IllegalArgumentException.class, () -> props(10, Duration.ZERO, Duration.ofMinutes(1)));
        assertThrows(IllegalArgumentException.class, () -> props(10, Duration.ofMinutes(2), Duration.ofMinutes(1)));
        assertThrows(IllegalArgumentException.class, () -> props(10, Duration.ofSeconds(-1), Duration.ofMinutes(1)));
    }

    @Test
    void timeCalculationsAreDeterministic() {
        var a = new OutboxRetryPolicy(props(10, Duration.ofSeconds(5), Duration.ofMinutes(30)), () -> 0.25);
        var b = new OutboxRetryPolicy(props(10, Duration.ofSeconds(5), Duration.ofMinutes(30)), () -> 0.25);
        assertEquals(a.decide(3, TRANSIENT, CLOCK.instant()), b.decide(3, TRANSIENT, CLOCK.instant()));
        // base 20s → [10s, 20s]; r=0.25 → 12.5s
        assertEquals(Duration.ofMillis(12_500), ((Retry) a.decide(3, TRANSIENT, CLOCK.instant())).delay());
    }
}
