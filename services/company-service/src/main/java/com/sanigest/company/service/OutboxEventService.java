package com.sanigest.company.service;

import com.sanigest.company.mappers.OutboxPayloadSerializer.OutboxSerializationException;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.Clock;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.sanigest.company.dtos.OutboxMessage;
import com.sanigest.company.entity.OutboxEvent;
import com.sanigest.company.repository.OutboxEventRepository;
import com.sanigest.company.mappers.OutboxPayloadSerializer;

/**
 * Registra eventos en el outbox dentro de la transacción de negocio en curso.
 * <p>
 * {@link Propagation#MANDATORY}: si no hay transacción activa, falla en lugar de guardar el evento por
 * separado. No usa REQUIRES_NEW, @Async ni AFTER_COMMIT, y no habla con Kafka: el evento queda PENDING
 * para el futuro publicador.
 */
@Service
public class OutboxEventService {

    private static final Logger log = LoggerFactory.getLogger(OutboxEventService.class);

    private final OutboxEventRepository repository;
    private final OutboxPayloadSerializer serializer;
    private final Clock clock;

    public OutboxEventService(OutboxEventRepository repository, OutboxPayloadSerializer serializer, Clock clock) {
        this.repository = repository;
        this.serializer = serializer;
        this.clock = clock;
    }

    /**
     * Serializa y guarda el evento (con flush, para que cualquier violación aparezca aquí y revierta la
     * transacción completa).
     *
     * @throws ServiceException INTERNAL si el payload no puede serializarse
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEvent append(OutboxMessage message) {
        Objects.requireNonNull(message, "message");
        if (!message.eventId().toString().equals(message.payload().id())) {
            throw new IllegalArgumentException("El id del payload no coincide con eventId");
        }
        String json;
        try {
            json = serializer.toJson(message.payload());
        } catch (OutboxSerializationException e) {
            throw new ServiceException(ErrorCode.INTERNAL, "No se pudo registrar el evento");
        }
        var event = new OutboxEvent(message.eventId(), message.aggregateType(), message.aggregateId(),
            message.eventType(), message.eventVersion(), message.topic(), message.partitionKey(), json, clock.instant());
        var saved = repository.saveAndFlush(event);
        log.info("Evento registrado en outbox: eventId={}, eventType={}, aggregateType={}, aggregateId={}, status={}",
            saved.getId(), saved.getEventType(), saved.getAggregateType(), saved.getAggregateId(), saved.getStatus());
        return saved;
    }
}
