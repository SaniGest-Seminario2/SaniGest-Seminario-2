package com.sanigest.messaging.kafka.producer;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sanigest.messaging.kafka.contract.DomainEvent;
import com.sanigest.messaging.kafka.contract.MessagingService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.TimeoutException;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

/** Publishing without a broker: {@link MockProducer} with manual confirmations. */
class KafkaEventPublisherTest {

    record SampleEvent(String id, String name) implements DomainEvent {}

    private final MockProducer<String, String> producer =
        new MockProducer<>(false, new StringSerializer(), new StringSerializer());
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final KafkaEventPublisher publisher = new KafkaEventPublisher(producer, mapper, Duration.ofSeconds(1));

    @Test
    void legacyPublishKeepsEventIdAsKey() throws Exception {
        CompletableFuture<Void> result = publisher.publish("topic.a", new SampleEvent("evt-1", "x")).toCompletableFuture();

        ProducerRecord<String, String> sent = producer.history().getFirst();
        assertEquals("evt-1", sent.key());
        assertEquals("topic.a", sent.topic());
        assertFalse(result.isDone(), "not confirmed before the broker's response");
        producer.completeNext();
        assertNull(result.get());
    }

    @Test
    void keyedPublishUsesExplicitPartitionKeyAndKeepsEventId() throws Exception {
        publisher.publish("topic.a", "aggregate-9", new SampleEvent("evt-2", "y"));

        ProducerRecord<String, String> sent = producer.history().getFirst();
        assertEquals("aggregate-9", sent.key());
        assertEquals("{\"id\":\"evt-2\",\"name\":\"y\"}", sent.value());
        assertEquals("evt-2", header(sent));
    }

    @Test
    void serializedPublishSendsPayloadVerbatim() throws Exception {
        String json = "{\"eventId\":\"e-3\",\"data\":{\"n\":1},\"protectedToken\":{\"ciphertext\":\"QUJD\"}}";

        CompletableFuture<Void> result = publisher.publishSerialized("topic.b", "inv-1", "e-3", json).toCompletableFuture();

        ProducerRecord<String, String> sent = producer.history().getFirst();
        assertEquals(json, sent.value(), "without reserializing or escaping");
        assertEquals("inv-1", sent.key());
        assertEquals("e-3", header(sent));
        assertFalse(result.isDone());
        producer.completeNext();
        assertNull(result.get());
    }

    @Test
    void serializedPublishRejectsNonObjectWithoutSending() {
        for (String invalid : new String[] {"\"texto\"", "[1,2]", "{roto", ""}) {
            var result = publisher.publishSerialized("t", "k", "e", invalid).toCompletableFuture();
            var error = assertThrows(ExecutionException.class, result::get);
            assertInstanceOf(IllegalArgumentException.class, error.getCause());
            assertFalse(error.getCause().getMessage().contains("roto"), "the message does not quote the payload");
        }
        assertTrue(producer.history().isEmpty());
    }

    @Test
    void brokerErrorPropagatesToCaller() {
        var result = publisher.publishSerialized("t", "k", "e", "{}").toCompletableFuture();
        producer.errorNext(new TimeoutException("no broker"));

        var error = assertThrows(ExecutionException.class, result::get);
        assertInstanceOf(TimeoutException.class, error.getCause());
    }

    @Test
    void synchronousSendFailureCompletesExceptionally() {
        producer.sendException = new org.apache.kafka.common.KafkaException("metadata");
        var result = publisher.publishSerialized("t", "k", "e", "{}").toCompletableFuture();

        assertTrue(result.isCompletedExceptionally());
    }

    @Test
    void nullArgumentsFailImmediately() {
        assertThrows(NullPointerException.class, () -> publisher.publish(null, new SampleEvent("a", "b")));
        assertThrows(NullPointerException.class, () -> publisher.publish("t", null, new SampleEvent("a", "b")));
        assertThrows(NullPointerException.class, () -> publisher.publishSerialized("t", "k", null, "{}"));
    }

    @Test
    void closeUsesBoundedTimeout() {
        publisher.close();
        assertTrue(producer.closed());
    }

    private static String header(ProducerRecord<String, String> record) {
        return new String(record.headers().lastHeader(MessagingService.EVENT_ID_HEADER).value(), StandardCharsets.UTF_8);
    }
}
