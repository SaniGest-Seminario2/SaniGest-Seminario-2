package com.sanigest.outbox;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Registra eventos en {@code outbox_events} dentro de la transacción de negocio en curso: el evento existe si y
 * solo si la transacción se confirma. No habla con Kafka; {@link OutboxRelay} publica después.
 * <p>
 * Exige una transacción activa: llamarlo fuera de una falla en lugar de guardar el evento por separado.
 */
public class OutboxWriter {

    private static final Logger log = LoggerFactory.getLogger(OutboxWriter.class);

    private final OutboxRepository repository;
    private final JsonMapper mapper;
    private final Clock clock;

    /**
     * @param mapper mapper propio de eventos, independiente de {@code spring.jackson.*}: fechas ISO-8601, UUID como
     *               texto y componentes de record como propiedades
     */
    public OutboxWriter(OutboxRepository repository, JsonMapper mapper, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Serializa y guarda el evento en estado PENDING. Una violación de la base (p. ej. un {@code eventId} repetido)
     * se propaga y revierte la transacción completa.
     *
     * @throws IllegalStateException si no hay una transacción activa o el payload no se puede serializar
     */
    public void append(OutboxMessage message) {
        Objects.requireNonNull(message, "message");
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("OutboxWriter.append exige una transacción activa");
        }
        repository.insert(message, toJson(message), clock.instant().truncatedTo(ChronoUnit.MICROS));
        log.info("Evento registrado en outbox: eventId={}, eventType={}, aggregateType={}, aggregateId={}",
            message.eventId(), message.eventType(), message.aggregateType(), message.aggregateId());
    }

    private String toJson(OutboxMessage message) {
        try {
            String json = mapper.writeValueAsString(message.payload());
            if (!mapper.readTree(json).isObject()) {
                throw new IllegalStateException("El payload del evento debe ser un objeto JSON");
            }
            return json;
        } catch (JacksonException e) {
            // Sin el mensaje de Jackson: podría incluir fragmentos del payload.
            throw new IllegalStateException("No se pudo serializar el evento " + message.eventType());
        }
    }
}
