package com.sanigest.notification.validation;

import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.exceptions.InvalidEventException;

/** Valida los mensajes de un topic contra su contrato. Una implementación por topic. */
public interface IncomingEventValidator {

    /**
     * @param value         valor del registro Kafka
     * @param eventIdHeader cabecera {@code event-id}, si existe; debe coincidir con {@code eventId}
     * @throws InvalidEventException si el mensaje no cumple el contrato (error permanente)
     */
    ValidatedEvent validate(String value, String eventIdHeader);
}
