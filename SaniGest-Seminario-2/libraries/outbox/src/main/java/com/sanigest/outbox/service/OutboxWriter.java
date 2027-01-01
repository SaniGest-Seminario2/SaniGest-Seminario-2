package com.sanigest.outbox.service;

import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.repository.OutboxRepository;
import com.sanigest.outbox.worker.OutboxRelay;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Records events in {@code outbox_events} within the business transaction in progress: the event exists if and
 * only if the transaction commits. It does not talk to Kafka; {@link OutboxRelay} publishes later.
 * <p>
 * Requires an active transaction: calling it outside one fails instead of saving the event separately.
 */
public class OutboxWriter {

    private static final Logger log = LoggerFactory.getLogger(OutboxWriter.class);

    private final OutboxRepository repository;
    private final JsonMapper mapper;
    private final Clock clock;

    /**
     * @param mapper the events' own mapper, independent of {@code spring.jackson.*}: ISO-8601 dates, UUIDs as text
     * and record components as properties
     */
    public OutboxWriter(OutboxRepository repository, JsonMapper mapper, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Serializes and saves the event in PENDING status. A database violation (e.g. a repeated {@code eventId}) is
     * propagated and rolls back the whole transaction.
     *
     * @throws IllegalStateException if there is no active transaction or the payload cannot be serialized
     */
    public void append(OutboxMessage message) {
        Objects.requireNonNull(message, "message");
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("OutboxWriter.append requires an active transaction");
        }
        repository.insert(message, toJson(message), clock.instant().truncatedTo(ChronoUnit.MICROS));
        log.info("Event recorded in the outbox: eventId={}, eventType={}, aggregateType={}, aggregateId={}",
            message.eventId(), message.eventType(), message.aggregateType(), message.aggregateId());
    }

    private String toJson(OutboxMessage message) {
        try {
            String json = mapper.writeValueAsString(message.payload());
            if (!mapper.readTree(json).isObject()) {
                throw new IllegalStateException("The event payload must be a JSON object");
            }
            return json;
        } catch (JacksonException exception) {
            // Without Jackson's message: it could include fragments of the payload.
            throw new IllegalStateException("Could not serialize the event " + message.eventType());
        }
    }
}
