package com.sanigest.notification.messaging.handler;

import java.time.Instant;
import com.sanigest.notification.dtos.ValidatedEvent;

/**
 * Applies the business effects of an event type/version within the Inbox's transaction. It must not make
 * external calls (SMTP, HTTP, gRPC, Kafka): only persist in Notification DB. If it fails, it throws an
 * exception and the full transaction (including the Inbox record) is rolled back.
 */
public interface IncomingEventHandler {

    String eventType();

    int eventVersion();

    void handle(ValidatedEvent event, Instant now);
}
