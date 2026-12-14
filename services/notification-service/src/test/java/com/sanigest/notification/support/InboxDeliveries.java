package com.sanigest.notification.support;

import com.sanigest.notification.validation.EventValidator;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.enums.InboxProcessingResult;
import com.sanigest.notification.messaging.CompanyInvitationKafkaConsumer;
import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.security.EventFingerprint;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Entrega un evento JSON por el mismo camino que el consumidor Kafka ({@link EventValidator} → {@link InboxEventService}),
 * sin broker ni endpoints de prueba.
 */
public final class InboxDeliveries {

    public static final String TOPIC = "company.invitation.delivery.v1";
    private static final AtomicLong OFFSETS = new AtomicLong();

    private InboxDeliveries() {}

    public static InboxProcessingResult deliver(EventValidator validator, InboxEventService inbox, String json, Instant now) {
        Instant at = now.truncatedTo(ChronoUnit.MICROS);
        var metadata = new KafkaRecordMetadata(CompanyInvitationKafkaConsumer.CONSUMER_NAME, TOPIC, 0,
            OFFSETS.incrementAndGet(), at, at, EventFingerprint.sha256Hex(json), json.getBytes(StandardCharsets.UTF_8).length);
        return inbox.process(validator.validate(json, null), metadata);
    }
}
