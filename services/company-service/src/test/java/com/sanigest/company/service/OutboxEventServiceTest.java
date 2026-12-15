package com.sanigest.company.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.contract.company.event.EncryptedInvitationToken;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import com.sanigest.company.dtos.OutboxMessage;
import com.sanigest.company.entity.OutboxEvent;
import com.sanigest.company.enums.OutboxStatus;
import com.sanigest.company.repository.OutboxEventRepository;
import com.sanigest.company.mappers.OutboxPayloadSerializer;

class OutboxEventServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-13T20:00:00Z");
    private static final UUID EVENT_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID INVITATION_ID = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");

    private final OutboxEventRepository repository = mock(OutboxEventRepository.class);
    private final OutboxPayloadSerializer serializer = spy(new OutboxPayloadSerializer());
    private final OutboxEventService service = new OutboxEventService(repository, serializer, Clock.fixed(NOW, ZoneOffset.UTC));

    private static CompanyInvitationCreatedEvent event(UUID eventId) {
        var data = new CompanyInvitationCreatedEvent.Data(INVITATION_ID, 10L, "Comercial del Caribe",
            "usuario@example.com", "CASHIER", UUID.fromString("99999999-9999-9999-9999-999999999999"),
            Instant.parse("2026-12-15T20:00:00Z"));
        return CompanyInvitationCreatedEvent.of(eventId, NOW, data,
            new EncryptedInvitationToken("AES-256-GCM", "invitation-key-v1", "bm9uY2U=", "Y2lwaGVydGV4dA=="));
    }

    private static OutboxMessage message(DomainEvent payload) {
        return new OutboxMessage(EVENT_ID, "company.invitation.created", 1, "COMPANY_INVITATION",
            INVITATION_ID.toString(), "company.invitation.delivery.v1", INVITATION_ID.toString(), payload);
    }

    @Test
    void serializesAndPersistsAPendingEventWithItsMetadata() {
        when(repository.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        var saved = service.append(message(event(EVENT_ID)));

        var captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(repository).saveAndFlush(captor.capture());
        var stored = captor.getValue();
        assertSame(stored, saved);
        assertEquals(EVENT_ID, stored.getId());
        assertEquals("company.invitation.created", stored.getEventType());
        assertEquals(1, stored.getEventVersion());
        assertEquals("COMPANY_INVITATION", stored.getAggregateType());
        assertEquals(INVITATION_ID.toString(), stored.getAggregateId());
        assertEquals("company.invitation.delivery.v1", stored.getTopic());
        assertEquals(INVITATION_ID.toString(), stored.getPartitionKey());
        assertEquals(OutboxStatus.PENDING, stored.getStatus());
        assertEquals(0, stored.getAttempts());
        assertEquals(NOW, stored.getNextAttemptAt());
    }

    @Test
    void payloadIsAJsonObjectWithTheDocumentedShape() {
        when(repository.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        var stored = service.append(message(event(EVENT_ID)));

        JsonNode json = JsonMapper.builder().build().readTree(stored.getPayload());
        assertTrue(json.isObject(), "No debe ser un JSON codificado dos veces como cadena");
        assertEquals(List.of("eventId", "eventType", "eventVersion", "occurredAt", "aggregateType", "aggregateId", "data",
            "protectedToken"), iterableNames(json));
        assertEquals(EVENT_ID.toString(), json.get("eventId").asString());
        assertEquals("company.invitation.created", json.get("eventType").asString());
        assertEquals(1, json.get("eventVersion").asInt());
        assertEquals("2026-12-13T20:00:00Z", json.get("occurredAt").asString());
        assertEquals(INVITATION_ID.toString(), json.get("aggregateId").asString());
        assertEquals(10, json.get("data").get("companyId").asLong());
        assertEquals("2026-12-15T20:00:00Z", json.get("data").get("expiresAt").asString());
        assertEquals(List.of("algorithm", "keyId", "nonce", "ciphertext"), iterableNames(json.get("protectedToken")));
        assertFalse(json.has("id"), "DomainEvent.id() no se serializa como propiedad adicional");
    }

    @Test
    void rejectsPayloadWhoseIdDiffersFromTheEventId() {
        assertThrows(IllegalArgumentException.class, () -> service.append(message(event(UUID.randomUUID()))));
        verifyNoInteractions(repository);
    }

    @Test
    void serializationFailureBecomesInternalErrorWithoutPersisting() {
        doThrow(new OutboxPayloadSerializer.OutboxSerializationException("boom")).when(serializer).toJson(any());

        var e = assertThrows(ServiceException.class, () -> service.append(message(event(EVENT_ID))));

        assertEquals(ErrorCode.INTERNAL, e.getCode());
        assertFalse(e.getMessage().contains("usuario@example.com"));
        verifyNoInteractions(repository);
    }

    @Test
    void nonObjectPayloadsAreRejected() {
        DomainEvent notAnObject = new StringLikeEvent(EVENT_ID.toString());
        assertThrows(OutboxPayloadSerializer.OutboxSerializationException.class, () -> serializer.toJson("texto"));
        assertThrows(OutboxPayloadSerializer.OutboxSerializationException.class, () -> serializer.toJson(List.of(1, 2)));
        assertDoesNotThrow(() -> serializer.toJson(notAnObject));
    }

    @Test
    void persistenceFailurePropagates() {
        doThrow(new DataAccessResourceFailureException("db down")).when(repository).saveAndFlush(any());
        assertThrows(DataAccessResourceFailureException.class, () -> service.append(message(event(EVENT_ID))));
    }

    @Test
    void requiresAnExistingTransactionAndHasNoKafkaDependency() throws Exception {
        var transactional = OutboxEventService.class.getMethod("append", OutboxMessage.class).getAnnotation(Transactional.class);
        assertEquals(Propagation.MANDATORY, transactional.propagation());

        var dependencies = Arrays.stream(OutboxEventService.class.getConstructors()[0].getParameterTypes())
            .map(Class::getSimpleName).sorted().toList();
        assertEquals(List.of("Clock", "OutboxEventRepository", "OutboxPayloadSerializer"), dependencies);
    }

    private static List<String> iterableNames(JsonNode node) {
        return node.propertyNames().stream().toList();
    }

    private record StringLikeEvent(String id) implements DomainEvent {}
}
