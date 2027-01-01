package com.sanigest.notification.entity;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class NotificationPayloadTest {

    static final Instant NOW = Instant.parse("2026-01-10T10:00:00.123456789Z");
    static final String PROTECTED = "{\"token\":{\"ciphertext\":\"c2VjcmV0\"}}";

    @Test
    void createsVersionedPayloadWithMicrosecondTimestamps() {
        var payload = NotificationPayload.create(UUID.randomUUID(), "{\"a\":1}", PROTECTED, NOW);
        assertEquals(NotificationPayload.CURRENT_VERSION, payload.getPayloadVersion());
        assertTrue(payload.hasProtectedData());
        assertEquals(Instant.parse("2026-01-10T10:00:00.123456Z"), payload.getCreatedAt());
        assertEquals(payload.getCreatedAt(), payload.getUpdatedAt());
    }

    @Test
    void requiresJsonObjects() {
        var id = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> NotificationPayload.create(id, null, null, NOW));
        assertThrows(IllegalArgumentException.class, () -> NotificationPayload.create(id, " ", null, NOW));
        assertThrows(IllegalArgumentException.class, () -> NotificationPayload.create(id, "[1]", null, NOW));
        assertThrows(IllegalArgumentException.class, () -> NotificationPayload.create(id, "{}", "\"x\"", NOW));
        assertThrows(NullPointerException.class, () -> NotificationPayload.create(null, "{}", null, NOW));
        assertFalse(NotificationPayload.create(id, "{}", null, NOW).hasProtectedData());
    }

    @Test
    void clearProtectedDataIsIdempotentAndRejectsTimeTravel() {
        var payload = NotificationPayload.create(UUID.randomUUID(), "{}", PROTECTED, NOW);
        assertThrows(IllegalArgumentException.class, () -> payload.clearProtectedData(NOW.minusSeconds(1)));
        assertTrue(payload.hasProtectedData());
        payload.clearProtectedData(NOW.plusSeconds(5));
        assertFalse(payload.hasProtectedData());
        assertNull(payload.getProtectedData());
        var updated = payload.getUpdatedAt();
        payload.clearProtectedData(NOW.plusSeconds(10));
        assertEquals(updated, payload.getUpdatedAt(), "second call without changes");
    }

    @Test
    void toStringDoesNotExposeContent() {
        var payload = NotificationPayload.create(UUID.randomUUID(), "{\"recipientEmail\":\"ana@example.com\"}",
            PROTECTED, NOW);
        assertFalse(payload.toString().contains("ana@example.com"));
        assertFalse(payload.toString().contains("c2VjcmV0"));
    }
}
