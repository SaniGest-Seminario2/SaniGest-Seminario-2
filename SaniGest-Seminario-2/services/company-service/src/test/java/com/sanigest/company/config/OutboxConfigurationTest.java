package com.sanigest.company.config;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import com.sanigest.company.entity.OutboxEvent;
import com.sanigest.company.service.OutboxClaimService;
import com.sanigest.company.utils.OutboxLogThrottle;
import com.sanigest.company.service.OutboxStateService;
import com.sanigest.company.support.MutableClock;

/** Startup validation of the publisher and the Kafka producer, and log throttling. */
class OutboxConfigurationTest {

    static final Duration S5 = Duration.ofSeconds(5);

    static CompanyKafkaProperties.Producer producer(Duration request, Duration delivery, int inFlight) {
        return new CompanyKafkaProperties.Producer(request, delivery, Duration.ofSeconds(3), Duration.ofMillis(200), inFlight);
    }

    static OutboxPublisherProperties publisher(int batch, int concurrency, Duration lease, Duration publishTimeout) {
        return new OutboxPublisherProperties(true, Duration.ofSeconds(2), batch, concurrency, lease, publishTimeout, 10,
            S5, Duration.ofMinutes(30), S5);
    }

    @Test
    void publisherPropertiesRejectUnsafeValues() {
        assertDoesNotThrow(() -> publisher(50, 5, Duration.ofMinutes(2), Duration.ofSeconds(15)));
        assertThrows(IllegalArgumentException.class, () -> publisher(0, 5, Duration.ofMinutes(2), Duration.ofSeconds(15)));
        assertThrows(IllegalArgumentException.class, () -> publisher(501, 5, Duration.ofMinutes(2), Duration.ofSeconds(15)));
        assertThrows(IllegalArgumentException.class, () -> publisher(50, 0, Duration.ofMinutes(2), Duration.ofSeconds(15)));
        assertThrows(IllegalArgumentException.class, () -> publisher(50, 65, Duration.ofMinutes(2), Duration.ofSeconds(15)));
        // The lease must cover the publication and recording the result.
        assertThrows(IllegalArgumentException.class, () -> publisher(50, 5, Duration.ofSeconds(20), Duration.ofSeconds(15)));
        assertThrows(IllegalArgumentException.class, () -> publisher(50, 5, Duration.ofMinutes(2), Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new OutboxPublisherProperties(true, Duration.ZERO, 50, 5,
            Duration.ofMinutes(2), Duration.ofSeconds(15), 10, S5, Duration.ofMinutes(30), S5));
    }

    @Test
    void claimLimitNeverExceedsFreeCapacityOrBatch() {
        var props = publisher(3, 5, Duration.ofMinutes(2), Duration.ofSeconds(15));
        assertEquals(3, props.claimLimit(5));
        assertEquals(2, props.claimLimit(2));
        assertEquals(0, props.claimLimit(0));
    }

    @Test
    void defaultsBindFromConfiguration() {
        new ApplicationContextRunner()
            .withUserConfiguration(KafkaConfiguration.class)
            .run(context -> {
                var props = context.getBean(OutboxPublisherProperties.class);
                assertTrue(props.enabled());
                assertEquals(Duration.ofSeconds(2), props.pollInterval());
                assertEquals(50, props.batchSize());
                assertEquals(5, props.maxConcurrency());
                assertEquals(Duration.ofMinutes(2), props.leaseDuration());
                assertEquals(Duration.ofSeconds(15), props.publishTimeout());
                assertEquals(10, props.maxAttempts());
                assertEquals(Duration.ofSeconds(5), props.initialBackoff());
                assertEquals(Duration.ofMinutes(30), props.maxBackoff());
                var kafka = context.getBean(CompanyKafkaProperties.class);
                assertEquals("localhost:9092", kafka.bootstrapServers());
                // The producer is lazy: it is neither created nor connected on startup.
                assertTrue(props.publishTimeout().compareTo(kafka.producer().worstCaseCompletion()) > 0);
            });
    }

    @Test
    void invalidPublisherConfigurationPreventsStartup() {
        new ApplicationContextRunner()
            .withUserConfiguration(KafkaConfiguration.class)
            .withPropertyValues("company.outbox.publisher.lease-duration=10s")
            .run(context -> assertNotNull(context.getStartupFailure()));
    }

    @Test
    void producerAlwaysUsesAcksAllAndIdempotence() {
        var kafka = new CompanyKafkaProperties("kafka:19092", "company-service", S5, producer(S5, Duration.ofSeconds(10), 5),
            Map.of("security.protocol", "SASL_SSL"));
        var client = kafka.clientProperties();
        assertEquals("all", client.get(ProducerConfig.ACKS_CONFIG));
        assertEquals("true", client.get(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG));
        assertEquals("10000", client.get(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG));
        assertEquals("5000", client.get(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG));
        assertEquals("3000", client.get(ProducerConfig.MAX_BLOCK_MS_CONFIG));
        assertEquals("5", client.get(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION));
        assertEquals("SASL_SSL", client.get("security.protocol"));
    }

    @Test
    void producerConfigurationCannotWeakenGuarantees() {
        for (String key : new String[] {"acks", "enable.idempotence", "retries", "max.in.flight.requests.per.connection",
            "transactional.id", "value.serializer"}) {
            var error = assertThrows(IllegalArgumentException.class, () -> new CompanyKafkaProperties("kafka:19092",
                "company-service", S5, producer(S5, Duration.ofSeconds(10), 5), Map.of(key, "secreto-valor")));
            assertFalse(error.getMessage().contains("secreto-valor"));
        }
        assertThrows(IllegalArgumentException.class, () -> producer(S5, S5, 5), "delivery < request + linger");
        assertThrows(IllegalArgumentException.class, () -> producer(S5, Duration.ofSeconds(10), 6), "idempotencia exige <= 5");
        assertThrows(IllegalArgumentException.class, () -> new CompanyKafkaProperties(" ", "company-service", S5,
            producer(S5, Duration.ofSeconds(10), 5), null));
    }

    @Test
    void kafkaPropertiesToStringHidesValues() {
        var kafka = new CompanyKafkaProperties("kafka:19092", "company-service", S5, producer(S5, Duration.ofSeconds(10), 5),
            Map.of("sasl.jaas.config", "org.apache.kafka.common.security.plain.PlainLoginModule required password=\"x\";"));
        assertFalse(kafka.toString().contains("password"));
        assertTrue(kafka.toString().contains("sasl.jaas.config"));
    }

    @Test
    void logThrottleAdmitsOncePerIntervalAndCountsSuppressed() {
        var clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
        var throttle = new OutboxLogThrottle(Duration.ofMinutes(1), clock);

        assertEquals(0, throttle.admit("broker"));
        assertNull(throttle.admit("broker"));
        assertNull(throttle.admit("broker"));
        assertEquals(0, throttle.admit("otra-clave"));
        clock.advance(Duration.ofMinutes(1));
        assertEquals(2, throttle.admit("broker"), "informa las repeticiones omitidas");
        assertNull(throttle.admit("broker"));
    }

    @Test
    void stateServiceSanitizesErrorCodes() {
        assertEquals("KAFKA_RETRIABLE:NetworkException", OutboxStateService.sanitize("KAFKA_RETRIABLE:NetworkException"));
        assertEquals("MAX_ATTEMPTS_EXCEEDED last=PUBLISH_TIMEOUT", OutboxStateService.sanitize("MAX_ATTEMPTS_EXCEEDED last=PUBLISH_TIMEOUT"));
        assertEquals("UNKNOWN", OutboxStateService.sanitize("persona@example.com"));
        assertEquals("UNKNOWN", OutboxStateService.sanitize("{\"token\":\"abc\"}"));
        assertEquals("UNKNOWN", OutboxStateService.sanitize("x".repeat(201)));
        assertEquals("UNKNOWN", OutboxStateService.sanitize(null));
    }

    @Test
    void workerIdIsUniquePerExecutionAndBounded() {
        String a = OutboxClaimService.newWorkerId();
        String b = OutboxClaimService.newWorkerId();
        assertNotEquals(a, b);
        assertTrue(a.length() <= OutboxEvent.LOCKED_BY_MAX);
        assertTrue(a.matches("[A-Za-z0-9._-]+"));
    }

}
