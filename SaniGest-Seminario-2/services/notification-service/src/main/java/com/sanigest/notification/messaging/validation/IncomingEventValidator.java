package com.sanigest.notification.messaging.validation;

import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.exceptions.InvalidEventException;

/** Validates a topic's messages against its contract. One implementation per topic. */
public interface IncomingEventValidator {

    /**
     * @param value         value of the Kafka record
     * @param eventIdHeader {@code event-id} header, if it exists; it must match {@code eventId}
     * @throws InvalidEventException if the message does not meet the contract (permanent error)
     */
    ValidatedEvent validate(String value, String eventIdHeader);
}
