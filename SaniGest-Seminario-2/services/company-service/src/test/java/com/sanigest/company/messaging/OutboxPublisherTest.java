package com.sanigest.company.messaging;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.sanigest.company.config.CompanyKafkaProperties;
import com.sanigest.company.security.InvitationEncryptionKeyProvider;
import com.sanigest.company.security.InvitationTokenEncryptionService;
import com.sanigest.messaging.kafka.contract.DomainEvent;
import com.sanigest.messaging.kafka.contract.MessagingService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.common.errors.NetworkException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import com.sanigest.company.config.OutboxPublisherProperties;
import com.sanigest.company.dtos.OutboxClaimedEvent;
import com.sanigest.company.service.OutboxClaimService;
import com.sanigest.company.utils.OutboxLogThrottle;
import com.sanigest.company.metrics.OutboxMetrics;
import com.sanigest.company.policy.OutboxRetryPolicy;
import com.sanigest.company.service.OutboxStateService;

/**
 * Publisher without a broker: simulated {@link MessagingService} with controlled
 * {@link CompletableFuture}s. The waits use {@code verify(..., timeout(..))}, without
 * {@code Thread.sleep}.
 */
class OutboxPublisherTest {

    static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    static final long WAIT = 5_000;
    static final String PAYLOAD = "{\"eventId\":\"e\",\"data\":{\"recipientEmail\":\"persona@example.com\"},"
        + "\"protectedToken\":{\"algorithm\":\"AES-256-GCM\",\"keyId\":\"k1\",\"nonce\":\"bm9uY2U=\",\"ciphertext\":\"Y2lmcmFkbw==\"}}";

    private final OutboxClaimService claims = mock(OutboxClaimService.class);
    private final OutboxStateService state = mock(OutboxStateService.class);
    private final MessagingService messaging = mock(MessagingService.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final OutboxMetrics metrics = new OutboxMetrics(registry);
    private ExecutorService executor;
    private OutboxPublisher publisher;

    @AfterEach
    void shutdown() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    static OutboxPublisherProperties props(int concurrency, Duration publishTimeout, int maxAttempts, Duration shutdownTimeout) {
        return new OutboxPublisherProperties(true, Duration.ofSeconds(2), 50, concurrency,
            publishTimeout.multipliedBy(4), publishTimeout, maxAttempts, Duration.ofSeconds(5), Duration.ofMinutes(30), shutdownTimeout);
    }

    private OutboxPublisher publisher(OutboxPublisherProperties props) {
        executor = Executors.newFixedThreadPool(props.maxConcurrency());
        // random = 1.0: delay = exact base (5s on the first attempt).
        var policy = new OutboxRetryPolicy(props, () -> 1.0);
        publisher = new OutboxPublisher(() -> messaging, claims, state, policy, props, metrics, CLOCK, executor,
            new OutboxLogThrottle(Duration.ofMinutes(1), CLOCK));
        return publisher;
    }

    private OutboxPublisher publisher() {
        return publisher(props(5, Duration.ofSeconds(5), 10, Duration.ofSeconds(5)));
    }

    static OutboxClaimedEvent event(int attempts) {
        UUID id = UUID.randomUUID();
        return new OutboxClaimedEvent(id, UUID.randomUUID(), "company.invitation.created", 1, "COMPANY_INVITATION",
            "inv-" + id, "company.invitation.delivery.v1", "inv-" + id, PAYLOAD, attempts, NOW.plusSeconds(60), false);
    }

    private CompletableFuture<Void> stubPublish(OutboxClaimedEvent event) {
        var future = new CompletableFuture<Void>();
        when(messaging.publishSerialized(event.topic(), event.partitionKey(), event.eventId().toString(), event.payload()))
            .thenReturn(future);
        return future;
    }

    private void claimReturns(OutboxClaimedEvent... events) {
        when(claims.claimAvailableEvents(anyInt())).thenReturn(Arrays.asList(events)).thenReturn(List.of());
    }

    /** The publisher's thread counts after calling the mock: a {@code verify} that passes does not mean it has counted. */
    private void awaitOne(String name) {
        long deadline = System.nanoTime() + java.time.Duration.ofMillis(WAIT).toNanos();
        while (count(name) < 1 && System.nanoTime() < deadline) Thread.onSpinWait();
        assertEquals(1.0, count(name));
    }

    private double count(String name) {
        return registry.find(name).counters().stream().mapToDouble(c -> c.count()).sum();
    }

    // 1, 9-13
    @Test
    void publishesStoredPayloadVerbatimAndMarksPublished() {
        var event = event(1);
        stubPublish(event).complete(null);
        claimReturns(event);
        when(state.markPublished(event.eventId(), event.claimId())).thenReturn(true);

        assertEquals(1, publisher().publishAvailableEvents());

        verify(state, timeout(WAIT)).markPublished(event.eventId(), event.claimId());
        // Same topic, same key (invitationId), same eventId and exactly the stored JSON.
        verify(messaging).publishSerialized("company.invitation.delivery.v1", event.partitionKey(),
            event.eventId().toString(), PAYLOAD);
        // A DomainEvent is never reserialized (there is no double serialization).
        verify(messaging, never()).publish(anyString(), any(DomainEvent.class));
        verify(messaging, never()).publish(anyString(), anyString(), any(DomainEvent.class));
        awaitOne(OutboxMetrics.PUBLISH_SUCCESS);
    }

    // 2
    @Test
    void marksPublishedOnlyAfterKafkaConfirms() {
        var event = event(1);
        var future = stubPublish(event);
        claimReturns(event);
        when(state.markPublished(any(), any())).thenReturn(true);

        publisher().publishAvailableEvents();
        verify(messaging, timeout(WAIT)).publishSerialized(anyString(), anyString(), anyString(), anyString());
        verify(state, after(200).never()).markPublished(any(), any());

        future.complete(null);
        verify(state, timeout(WAIT)).markPublished(event.eventId(), event.claimId());
    }

    // 3, 5
    @Test
    void transientErrorSchedulesRetryWithBackoff() {
        var event = event(2);
        stubPublish(event).completeExceptionally(new NetworkException("broker caído"));
        claimReturns(event);
        when(state.scheduleRetry(any(), any(), any(), anyString())).thenReturn(true);

        publisher().publishAvailableEvents();

        // Second attempt: base 10s, without jitter → now + 10s.
        verify(state, timeout(WAIT)).scheduleRetry(event.eventId(), event.claimId(), NOW.plusSeconds(10),
            "KAFKA_RETRIABLE:NetworkException");
        verify(state, never()).markPublished(any(), any());
        awaitOne(OutboxMetrics.PUBLISH_RETRY);
    }

    // 4, 20
    @Test
    void timeoutSchedulesRetryAndLateConfirmationIsIgnored() {
        var event = event(1);
        var future = stubPublish(event);
        claimReturns(event);
        when(state.scheduleRetry(any(), any(), any(), anyString())).thenReturn(true);

        publisher(props(1, Duration.ofMillis(100), 10, Duration.ofSeconds(5))).publishAvailableEvents();

        verify(state, timeout(WAIT)).scheduleRetry(event.eventId(), event.claimId(), NOW.plusSeconds(5), "PUBLISH_TIMEOUT");
        // Kafka confirms after the timeout: ambiguous result; the status is not touched (the retry will reuse
        // the same eventId).
        future.complete(null);
        verify(state, after(200).never()).markPublished(any(), any());
    }

    // 6
    @Test
    void exhaustedAttemptsMarkFailed() {
        var event = event(3);
        stubPublish(event).completeExceptionally(new NetworkException("x"));
        claimReturns(event);
        when(state.markFailed(any(), any(), anyString())).thenReturn(true);

        publisher(props(5, Duration.ofSeconds(5), 3, Duration.ofSeconds(5))).publishAvailableEvents();

        verify(state, timeout(WAIT)).markFailed(event.eventId(), event.claimId(),
            "MAX_ATTEMPTS_EXCEEDED last=KAFKA_RETRIABLE:NetworkException");
        verify(state, never()).scheduleRetry(any(), any(), any(), anyString());
    }

    // 7
    @Test
    void permanentErrorMarksFailedOnFirstAttempt() {
        var event = event(1);
        stubPublish(event).completeExceptionally(new IllegalArgumentException("The payload must be a JSON object"));
        claimReturns(event);
        when(state.markFailed(any(), any(), anyString())).thenReturn(true);

        publisher().publishAvailableEvents();

        verify(state, timeout(WAIT)).markFailed(event.eventId(), event.claimId(), "INVALID_PAYLOAD");
        awaitOne(OutboxMetrics.PUBLISH_FAILURE);
    }

    // 8
    @Test
    void staleClaimResultIsDiscardedSafely() {
        var event = event(1);
        stubPublish(event).complete(null);
        claimReturns(event);
        when(state.markPublished(any(), any())).thenReturn(false);

        publisher().publishAvailableEvents();

        verify(state, timeout(WAIT)).markPublished(event.eventId(), event.claimId());
        verify(state, never()).scheduleRetry(any(), any(), any(), anyString());
        verify(state, never()).markFailed(any(), any(), anyString());
        verify(state, timeout(WAIT).times(1)).markPublished(any(), any());
        awaitOne(OutboxMetrics.CLAIM_STALE);
    }

    // 14
    @Test
    void publisherCannotDecryptTokens() {
        for (var constructor : OutboxPublisher.class.getDeclaredConstructors()) {
            for (Class<?> type : constructor.getParameterTypes()) {
                assertNotEquals(InvitationEncryptionKeyProvider.class, type);
                assertNotEquals(InvitationTokenEncryptionService.class, type);
            }
        }
        var event = event(1);
        stubPublish(event).complete(null);
        claimReturns(event);
        when(state.markPublished(any(), any())).thenReturn(true);
        publisher().publishAvailableEvents();
        // The ciphertext goes out exactly as it was stored.
        verify(messaging, timeout(WAIT)).publishSerialized(anyString(), anyString(), anyString(),
            eq(PAYLOAD));
    }

    // 15
    @Test
    void oneFailureDoesNotStopOtherEvents() {
        var failing = event(1);
        var ok = event(1);
        stubPublish(ok).complete(null);
        when(messaging.publishSerialized(eq(failing.topic()), eq(failing.partitionKey()), eq(failing.eventId().toString()), anyString()))
            .thenThrow(new IllegalStateException("synchronous failure"));
        claimReturns(failing, ok);
        when(state.scheduleRetry(any(), any(), any(), anyString())).thenReturn(true);
        when(state.markPublished(any(), any())).thenReturn(true);

        assertEquals(2, publisher().publishAvailableEvents());

        verify(state, timeout(WAIT)).scheduleRetry(eq(failing.eventId()), eq(failing.claimId()), any(), eq("UNEXPECTED:IllegalStateException"));
        verify(state, timeout(WAIT)).markPublished(ok.eventId(), ok.claimId());
    }

    // 16
    @Test
    void neverClaimsMoreThanFreeCapacity() {
        var first = event(1);
        var second = event(1);
        var f1 = stubPublish(first);
        var f2 = stubPublish(second);
        when(claims.claimAvailableEvents(anyInt())).thenReturn(List.of(first, second)).thenReturn(List.of());
        when(state.markPublished(any(), any())).thenReturn(true);
        var publisher = publisher(props(2, Duration.ofSeconds(5), 10, Duration.ofSeconds(5)));

        assertEquals(2, publisher.publishAvailableEvents());
        verify(claims).claimAvailableEvents(2);
        assertEquals(2, publisher.inFlight());

        // Without free capacity: nothing is claimed (neither attempts nor leases are consumed).
        assertEquals(0, publisher.publishAvailableEvents());
        verify(claims, times(1)).claimAvailableEvents(anyInt());

        f1.complete(null);
        verify(state, timeout(WAIT)).markPublished(first.eventId(), first.claimId());
        verify(state, timeout(WAIT).times(1)).markPublished(any(), any());
        f2.complete(null);
        verify(state, timeout(WAIT).times(2)).markPublished(any(), any());
    }

    @Test
    void releasesUnusedCapacityWhenFewerEventsAreClaimed() {
        var only = event(1);
        var future = stubPublish(only);
        when(claims.claimAvailableEvents(anyInt())).thenReturn(List.of(only)).thenReturn(List.of());
        var publisher = publisher(props(3, Duration.ofSeconds(5), 10, Duration.ofSeconds(5)));

        publisher.publishAvailableEvents();
        assertEquals(1, publisher.inFlight());
        publisher.publishAvailableEvents();
        verify(claims).claimAvailableEvents(2);
        future.complete(null);
    }

    // 17
    @Test
    void noEventsMeansNoPublication() {
        when(claims.claimAvailableEvents(anyInt())).thenReturn(List.of());

        assertEquals(0, publisher().publishAvailableEvents());

        verifyNoInteractions(messaging, state);
        assertEquals(0, publisher.inFlight());
    }

    @Test
    void unavailableProducerDoesNotClaimEvents() {
        var props = props(5, Duration.ofSeconds(5), 10, Duration.ofSeconds(5));
        executor = Executors.newFixedThreadPool(1);
        var publisher = new OutboxPublisher(() -> { throw new IllegalStateException("no DNS"); }, claims, state,
            new OutboxRetryPolicy(props, () -> 1.0), props, metrics, CLOCK, executor,
            new OutboxLogThrottle(Duration.ofMinutes(1), CLOCK));

        assertEquals(0, publisher.publishAvailableEvents());
        verifyNoInteractions(claims, state);
        assertEquals(0, publisher.inFlight());
    }

    @Test
    void claimFailureReleasesCapacity() {
        when(claims.claimAvailableEvents(anyInt())).thenThrow(new org.springframework.dao.QueryTimeoutException("db"));

        assertEquals(0, publisher().publishAvailableEvents());
        assertEquals(0, publisher.inFlight());
    }

    // 18
    @Test
    void schedulerExistsOnlyWhenEnabled() {
        var runner = new ApplicationContextRunner()
            .withBean(OutboxPublisher.class, () -> mock(OutboxPublisher.class))
            .withUserConfiguration(OutboxPublisherScheduler.class);

        runner.withPropertyValues("company.outbox.publisher.enabled=false")
            .run(context -> assertTrue(context.getBeansOfType(OutboxPublisherScheduler.class).isEmpty()));
        runner.withPropertyValues("company.outbox.publisher.enabled=true", "company.outbox.publisher.poll-interval=1h")
            .run(context -> assertEquals(1, context.getBeansOfType(OutboxPublisherScheduler.class).size()));
        runner.withPropertyValues("company.outbox.publisher.poll-interval=1h")
            .run(context -> assertEquals(1, context.getBeansOfType(OutboxPublisherScheduler.class).size()));
    }

    // 19
    @Test
    void failureToMarkPublishedLeavesEventForLeaseRecovery() {
        var event = event(1);
        stubPublish(event).complete(null);
        claimReturns(event);
        when(state.markPublished(any(), any())).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("db caída"));

        publisher().publishAvailableEvents();

        verify(state, timeout(WAIT)).markPublished(event.eventId(), event.claimId());
        // Neither retry nor FAILED: the event is still PROCESSING and the lease will recover it (with the same eventId).
        verify(state, after(200).never()).scheduleRetry(any(), any(), any(), anyString());
        verify(state, never()).markFailed(any(), any(), anyString());
        assertEquals(0, publisher.inFlight());
    }

    // 21
    @Test
    void shutdownStopsClaimingAndLetsInFlightPublicationsFinish() throws Exception {
        var event = event(1);
        var future = stubPublish(event);
        claimReturns(event);
        when(state.markPublished(any(), any())).thenReturn(true);
        var publisher = publisher();
        publisher.publishAvailableEvents();
        verify(messaging, timeout(WAIT)).publishSerialized(anyString(), anyString(), anyString(), anyString());

        var stopping = CompletableFuture.runAsync(publisher::stop);
        future.complete(null);
        stopping.get(WAIT, TimeUnit.MILLISECONDS);

        verify(state).markPublished(event.eventId(), event.claimId());
        assertFalse(publisher.isRunning());
        assertEquals(0, publisher.publishAvailableEvents());
        verify(claims, times(1)).claimAvailableEvents(anyInt());
    }

    @Test
    void shutdownTimeoutInterruptsWithoutTouchingState() throws Exception {
        var event = event(1);
        stubPublish(event); // it is never confirmed
        claimReturns(event);
        var publisher = publisher(props(1, Duration.ofSeconds(30), 10, Duration.ofMillis(100)));
        publisher.publishAvailableEvents();
        verify(messaging, timeout(WAIT)).publishSerialized(anyString(), anyString(), anyString(), anyString());

        CompletableFuture.runAsync(publisher::stop).get(WAIT, TimeUnit.MILLISECONDS);

        assertTrue(executor.isShutdown());
        // Neither PUBLISHED nor retry: the lease will expire and another cycle will recover it.
        verifyNoInteractions(state);
    }

    @Test
    void publishTimeoutMustExceedKafkaCompletionTime() {
        var kafka = new CompanyKafkaProperties("localhost:9092", "company-service", Duration.ofSeconds(5),
            new CompanyKafkaProperties.Producer(Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(3),
                Duration.ofMillis(200), 5), null);
        var tooShort = props(5, Duration.ofSeconds(13), 10, Duration.ofSeconds(5));
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<MessagingService> provider =
            mock(org.springframework.beans.factory.ObjectProvider.class);
        assertThrows(IllegalArgumentException.class, () -> new OutboxPublisher(provider, claims, state,
            new OutboxRetryPolicy(tooShort), tooShort, kafka, metrics, CLOCK));
    }
}
