package com.sanigest.outbox.policy;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import com.sanigest.outbox.config.properties.OutboxProperties;
import com.sanigest.outbox.policy.OutboxRetryPolicy.Fail;
import com.sanigest.outbox.policy.OutboxRetryPolicy.Retry;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.NetworkException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SaslAuthenticationException;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.errors.TopicAuthorizationException;
import org.junit.jupiter.api.Test;

class OutboxRetryPolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");
    private static final Throwable TRANSIENT = new ExecutionException(new NetworkException("red"));

    /** random = 1.0: without reduction from jitter, the wait is exactly the base. */
    private final OutboxRetryPolicy noJitter = policy(10, Duration.ofSeconds(5), Duration.ofMinutes(30), 1.0);

    private static OutboxRetryPolicy policy(int maxAttempts, Duration initial, Duration max, double random) {
        return new OutboxRetryPolicy(new OutboxProperties(true, Duration.ofSeconds(2), 50, Duration.ofMinutes(2),
            Duration.ofSeconds(15), maxAttempts, initial, max, Duration.ofSeconds(5),
            new OutboxProperties.Kafka("localhost:9092", "", Duration.ofSeconds(5), Duration.ofSeconds(10),
                Duration.ofSeconds(3), Duration.ofSeconds(5), null), "audit.events.v1"), () -> random);
    }

    private static Duration delay(OutboxRetryPolicy policy, int attempts, Throwable failure) {
        return Duration.between(NOW, assertInstanceOf(Retry.class, policy.decide(attempts, failure, NOW)).nextAttemptAt());
    }

    @Test
    void waitDoublesOnEachAttemptUpToTheMaximum() {
        long[] expected = {5, 10, 20, 40, 80, 160};
        for (int attempt = 1; attempt <= expected.length; attempt++) {
            assertEquals(Duration.ofSeconds(expected[attempt - 1]), delay(noJitter, attempt, TRANSIENT), "attempt " + attempt);
        }
        assertEquals(Duration.ofMinutes(30), noJitter.backoffDelay(10)); // 5s x 512 = 42m40s > 30m
    }

    @Test
    void jitterStaysBetweenHalfAndTheWholeBase() {
        assertEquals(Duration.ofSeconds(20), delay(policy(10, Duration.ofSeconds(5), Duration.ofMinutes(30), 0.0), 4, TRANSIENT));
        assertEquals(Duration.ofSeconds(30), delay(policy(10, Duration.ofSeconds(5), Duration.ofMinutes(30), 0.5), 4, TRANSIENT));
        assertEquals(Duration.ofSeconds(40), delay(policy(10, Duration.ofSeconds(5), Duration.ofMinutes(30), 7.0), 4, TRANSIENT));
    }

    @Test
    void hugeAttemptCountsDoNotOverflow() {
        var policy = policy(100, Duration.ofDays(1), Duration.ofDays(3650), 1.0);
        for (int attempt : new int[] {30, 61, 62, 63, 64, 99, Integer.MAX_VALUE}) {
            assertEquals(Duration.ofDays(3650), policy.backoffDelay(attempt), "attempt " + attempt);
        }
    }

    @Test
    void exhaustedAttemptsFailWithTheLastError() {
        assertInstanceOf(Retry.class, noJitter.decide(9, TRANSIENT, NOW));
        assertEquals(new Fail("MAX_ATTEMPTS_EXCEEDED last=KAFKA:NetworkException"), noJitter.decide(10, TRANSIENT, NOW));
    }

    @Test
    void permanentErrorsFailOnTheFirstAttemptWithoutTheExceptionMessage() {
        for (Throwable error : List.of(new InvalidTopicException("x"), new RecordTooLargeException("x"),
                new SerializationException("x"), new IllegalArgumentException("payload with persona@example.com"))) {
            var fail = assertInstanceOf(Fail.class, noJitter.decide(1, new ExecutionException(error), NOW));
            assertEquals("KAFKA:" + error.getClass().getSimpleName(), fail.code());
        }
    }

    @Test
    void transientErrorsAreNotOperational() {
        for (Throwable error : List.of(new TimeoutException(), new CompletionException(new NetworkException("x")),
                new org.apache.kafka.common.errors.TimeoutException("no metadata"), new IllegalStateException("x"))) {
            var retry = assertInstanceOf(Retry.class, noJitter.decide(1, error, NOW));
            assertFalse(retry.operational(), error.toString());
            assertEquals(NOW.plusSeconds(5), retry.nextAttemptAt(), error.toString());
        }
        assertEquals("PUBLISH_TIMEOUT", ((Retry) noJitter.decide(1, new TimeoutException(), NOW)).code());
    }

    @Test
    void operationalErrorsWaitTheMaximumAndStayBounded() {
        for (Throwable error : List.of(new TopicAuthorizationException("acl"), new SaslAuthenticationException("sasl"),
                new KafkaException("other"))) {
            var retry = assertInstanceOf(Retry.class, noJitter.decide(1, new ExecutionException(error), NOW));
            assertTrue(retry.operational(), error.toString());
            assertEquals(NOW.plus(Duration.ofMinutes(30)), retry.nextAttemptAt(), error.toString());
            assertInstanceOf(Fail.class, noJitter.decide(10, error, NOW));
        }
    }
}
