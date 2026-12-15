package com.sanigest.notification.handlers;

import java.time.Instant;
import com.sanigest.notification.dtos.ValidatedEvent;

/**
 * Aplica los efectos de negocio de un tipo/versión de evento dentro de la transacción del Inbox. No debe hacer
 * llamadas externas (SMTP, HTTP, gRPC, Kafka): solo persistir en Notification DB. Si falla, lanza una excepción
 * y la transacción completa (incluido el registro Inbox) se revierte.
 */
public interface IncomingEventHandler {

    String eventType();

    int eventVersion();

    void handle(ValidatedEvent event, Instant now);
}
