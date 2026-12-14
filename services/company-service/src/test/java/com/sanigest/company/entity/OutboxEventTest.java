package com.sanigest.company.entity;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.sanigest.company.enums.OutboxStatus;

class OutboxEventTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-13T20:00:00Z"), ZoneOffset.UTC);
    private static final UUID EVENT_ID = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private static final String PAYLOAD = "{\"eventId\":\"00000000-0000-0000-0000-0000000000aa\",\"recipient\":\"privado@example.com\"}";

    private static OutboxEvent event() {
        return new OutboxEvent(EVENT_ID, "COMPANY_INVITATION", "inv-1", "company.invitation.created", 1,
            "company.invitation.delivery.v1", "inv-1", PAYLOAD, CLOCK.instant());
    }

    @Test
    void createsPendingEventWithInitialPublicationState() {
        var event = event();

        assertEquals(EVENT_ID, event.getId());
        assertEquals("COMPANY_INVITATION", event.getAggregateType());
        assertEquals("inv-1", event.getAggregateId());
        assertEquals("company.invitation.created", event.getEventType());
        assertEquals(1, event.getEventVersion());
        assertEquals("company.invitation.delivery.v1", event.getTopic());
        assertEquals("inv-1", event.getPartitionKey());
        assertEquals(PAYLOAD, event.getPayload());
        assertEquals(OutboxStatus.PENDING, event.getStatus());
        assertEquals(0, event.getAttempts());
        assertEquals(CLOCK.instant(), event.getNextAttemptAt());
        assertEquals(CLOCK.instant(), event.getCreatedAt());
        assertEquals(CLOCK.instant(), event.getUpdatedAt());
        assertNull(event.getPublishedAt());
        assertNull(event.getLastError());
        assertNull(event.getLockedBy());
        assertNull(event.getLockedUntil());
        assertNull(event.getVersion());
    }

    @Test
    void keepsTheGivenIdentifier() {
        assertEquals(event().getId(), event().getId());
    }

    @Test
    void rejectsMissingFields() {
        Instant now = CLOCK.instant();
        assertThrows(NullPointerException.class, () -> new OutboxEvent(null, "A", "1", "t", 1, "topic", "k", PAYLOAD, now));
        assertThrows(IllegalArgumentException.class, () -> new OutboxEvent(EVENT_ID, " ", "1", "t", 1, "topic", "k", PAYLOAD, now));
        assertThrows(IllegalArgumentException.class, () -> new OutboxEvent(EVENT_ID, "A", null, "t", 1, "topic", "k", PAYLOAD, now));
        assertThrows(IllegalArgumentException.class, () -> new OutboxEvent(EVENT_ID, "A", "1", "", 1, "topic", "k", PAYLOAD, now));
        assertThrows(IllegalArgumentException.class, () -> new OutboxEvent(EVENT_ID, "A", "1", "t", 1, null, "k", PAYLOAD, now));
        assertThrows(IllegalArgumentException.class, () -> new OutboxEvent(EVENT_ID, "A", "1", "t", 1, "topic", " ", PAYLOAD, now));
        assertThrows(IllegalArgumentException.class, () -> new OutboxEvent(EVENT_ID, "A", "1", "t", 1, "topic", "k", " ", now));
        assertThrows(NullPointerException.class, () -> new OutboxEvent(EVENT_ID, "A", "1", "t", 1, "topic", "k", PAYLOAD, null));
        assertThrows(IllegalArgumentException.class,
            () -> new OutboxEvent(EVENT_ID, "A", "1", "t", 1, "x".repeat(250), "k", PAYLOAD, now));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsInvalidVersions(int version) {
        assertThrows(IllegalArgumentException.class, () -> new OutboxEvent(EVENT_ID, "A", "1", "t", version, "topic", "k",
            PAYLOAD, CLOCK.instant()));
    }

    @Test
    void toStringOmitsThePayload() {
        var text = event().toString();
        assertFalse(text.contains("privado@example.com"));
        assertFalse(text.contains("recipient"));
        assertTrue(text.contains(EVENT_ID.toString()));
    }
}
