package com.sanigest.notification.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.entity.InboxEvent;
import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.entity.NotificationPayload;
import com.sanigest.notification.entity.RejectedKafkaMessage;
import com.sanigest.notification.enums.status.InboxProcessingResult;
import com.sanigest.notification.enums.status.InboxStatus;
import com.sanigest.notification.enums.status.NotificationStatus;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.exceptions.InboxErrors;
import com.sanigest.notification.exceptions.UnsupportedEventException;
import com.sanigest.notification.messaging.handler.CompanyInvitationEventHandler;
import com.sanigest.notification.messaging.handler.IncomingEventHandler;
import com.sanigest.notification.messaging.validation.EventValidator;
import com.sanigest.notification.metrics.InboxMetrics;
import com.sanigest.notification.repository.InboxEventRepository;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;
import com.sanigest.notification.repository.RejectedKafkaMessageRepository;
import com.sanigest.notification.support.InvitationEventFixtures;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.lang.reflect.Constructor;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;

/**
 * Logic of {@link InboxEventService} with mock repositories and a fixed clock. The transactional and concurrency
 * guarantees are tested against PostgreSQL in {@code InboxEventServiceIntegrationTest}.
 */
class InboxEventServiceTest {

    static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    static final Instant OCCURRED = NOW.minus(Duration.ofMinutes(5));

    private final InboxEventRepository inbox = mock(InboxEventRepository.class);
    private final RejectedKafkaMessageRepository rejected = mock(RejectedKafkaMessageRepository.class);
    private final NotificationRepository notifications = mock(NotificationRepository.class);
    private final NotificationPayloadRepository payloads = mock(NotificationPayloadRepository.class);
    private final InboxMetrics metrics = new InboxMetrics(new SimpleMeterRegistry());
    private final EventValidator validator = new EventValidator(EventValidator.DEFAULT_MAX_MESSAGE_BYTES);
    private final CompanyInvitationEventHandler handler = new CompanyInvitationEventHandler(notifications, payloads,
        mock(com.sanigest.notification.repository.InvitationObsolescenceRepository.class), metrics);
    private final InboxEventService service =
        new InboxEventService(inbox, rejected, List.of(handler), Clock.fixed(NOW, ZoneOffset.UTC));
    private final KafkaRecordMetadata metadata = new KafkaRecordMetadata("test-consumer", "company.invitation.delivery.v1",
        1, 42, OCCURRED, NOW, "a".repeat(64), 900);

    private InvitationEventFixtures.Fixture fixture;
    private ValidatedEvent event;

    @BeforeEach
    void setUp() {
        fixture = InvitationEventFixtures.valid(OCCURRED);
        event = validator.validate(fixture.json(), null);
        when(notifications.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(payloads.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(inbox.markProcessed(any(), any())).thenReturn(true);
    }

    private InboxEvent existing(String fingerprint, InboxStatus status) {
        var row = status == InboxStatus.REJECTED
            ? InboxEvent.rejected(event.eventId(), event.eventType(), 1, "company-service", event.aggregateType(),
                event.aggregateId(), fingerprint, OCCURRED, metadata, NOW, "X")
            : InboxEvent.received(new ValidatedEvent(event.eventId(), event.eventType(), 1, OCCURRED, "company-service",
                event.aggregateType(), event.aggregateId(), fingerprint, event.payload()), metadata, NOW);
        if (status == InboxStatus.PROCESSED) {
            try {
                var field = InboxEvent.class.getDeclaredField("status");
                field.setAccessible(true);
                field.set(row, InboxStatus.PROCESSED);
            } catch (ReflectiveOperationException exception) {
                throw new AssertionError(exception);
            }
        }
        return row;
    }

    // 1, 2, 3, 4, 5
    @Test
    void newEventRegistersInboxCreatesNotificationWithPayloadAndMarksProcessed() {
        when(inbox.insertIfAbsent(any())).thenReturn(true);

        assertEquals(InboxProcessingResult.PROCESSED, service.process(event, metadata));

        var inboxRow = ArgumentCaptor.forClass(InboxEvent.class);
        var order = inOrder(inbox, notifications, payloads);
        order.verify(inbox).insertIfAbsent(inboxRow.capture());
        order.verify(notifications).saveAndFlush(any());
        order.verify(payloads).saveAndFlush(any());
        order.verify(inbox).markProcessed(inboxRow.getValue().getId(), NOW);

        var row = inboxRow.getValue();
        assertEquals("test-consumer", row.getConsumerName());
        assertEquals(fixture.eventId(), row.getEventId());
        assertEquals(InboxStatus.RECEIVED, row.getStatus());
        assertEquals(event.fingerprint(), row.getPayloadFingerprint());
        assertEquals(1, row.getPartitionNumber());
        assertEquals(42L, row.getKafkaOffset());
        assertEquals(OCCURRED, row.getOccurredAt());
        assertEquals(NOW, row.getReceivedAt());
        assertEquals("company-service", row.getSourceService());

        var notification = ArgumentCaptor.forClass(Notification.class);
        verify(notifications).saveAndFlush(notification.capture());
        var savedNotification = notification.getValue();
        assertEquals(fixture.eventId(), savedNotification.getSourceEventId());
        assertNotEquals(fixture.eventId(), savedNotification.getId(), "notificationId is not the eventId");
        assertNotEquals(fixture.invitationId(), savedNotification.getId(), "nor the invitationId");
        assertEquals("company-service", savedNotification.getSourceService());
        assertEquals(42L, savedNotification.getCompanyId());
        assertEquals(fixture.invitationId().toString(), savedNotification.getReferenceId());
        assertEquals(NotificationType.COMPANY_INVITATION, savedNotification.getType());
        assertEquals(NotificationChannel.EMAIL, savedNotification.getChannel());
        assertEquals("ana@example.com", savedNotification.getRecipient());
        assertEquals("company-invitation", savedNotification.getTemplateKey());
        assertEquals(1, savedNotification.getTemplateVersion());
        assertEquals(NotificationStatus.PENDING, savedNotification.getStatus());
        assertEquals(0, savedNotification.getAttempts());
        assertEquals(fixture.event().data().expiresAt(), savedNotification.getExpiresAt());

        var payload = ArgumentCaptor.forClass(NotificationPayload.class);
        verify(payloads).saveAndFlush(payload.capture());
        assertEquals(savedNotification.getId(), payload.getValue().getNotificationId());
        assertTrue(payload.getValue().hasProtectedData());
        verifyNoInteractions(rejected);
    }

    // 18
    @Test
    void protectedDataKeepsEncryptedTokenExactlyAndNoPlainToken() {
        when(inbox.insertIfAbsent(any())).thenReturn(true);
        service.process(event, metadata);
        var payload = ArgumentCaptor.forClass(NotificationPayload.class);
        verify(payloads).saveAndFlush(payload.capture());
        String data = payload.getValue().getProtectedData();
        var token = fixture.event().protectedToken();
        assertTrue(data.contains("\"ciphertext\":\"" + token.ciphertext() + "\""));
        assertTrue(data.contains("\"nonce\":\"" + token.nonce() + "\""));
        assertTrue(data.contains("\"keyId\":\"test-key-v1\""));
        assertTrue(data.contains("\"algorithm\":\"AES-256-GCM\""));
        assertFalse(data.contains(fixture.rawToken()), "no token in the clear: it is not decrypted");
        assertFalse(payload.getValue().getTemplateData().contains(fixture.rawToken()));
        assertFalse(payload.getValue().getTemplateData().contains("invitedBy"), "data minimization");
    }

    // 6, 7, 20
    @Test
    void duplicateWithSameFingerprintHasNoEffects() {
        when(inbox.insertIfAbsent(any())).thenReturn(false);
        when(inbox.findByConsumerNameAndEventId("test-consumer", fixture.eventId()))
            .thenReturn(Optional.of(existing(event.fingerprint(), InboxStatus.PROCESSED)));

        assertEquals(InboxProcessingResult.DUPLICATE, service.process(event, metadata));

        verifyNoInteractions(notifications, payloads, rejected);
        verify(inbox, never()).markProcessed(any(), any());
    }

    // 8
    @Test
    void sameEventIdWithDifferentFingerprintIsConflictAndQuarantined() {
        when(inbox.insertIfAbsent(any())).thenReturn(false);
        when(inbox.findByConsumerNameAndEventId("test-consumer", fixture.eventId()))
            .thenReturn(Optional.of(existing("b".repeat(64), InboxStatus.PROCESSED)));

        assertEquals(InboxProcessingResult.CONFLICT, service.process(event, metadata));

        var quarantined = ArgumentCaptor.forClass(RejectedKafkaMessage.class);
        verify(rejected).insertIfAbsent(quarantined.capture());
        assertEquals(InboxErrors.EVENT_ID_CONFLICT, quarantined.getValue().getErrorCode());
        assertEquals(fixture.eventId(), quarantined.getValue().getEventId());
        assertEquals(event.fingerprint(), quarantined.getValue().getPayloadFingerprint());
        assertEquals(42L, quarantined.getValue().getKafkaOffset());
        verifyNoInteractions(notifications, payloads);
    }

    @Test
    void previouslyRejectedEventStaysRejected() {
        when(inbox.insertIfAbsent(any())).thenReturn(false);
        when(inbox.findByConsumerNameAndEventId(any(), any()))
            .thenReturn(Optional.of(existing(event.fingerprint(), InboxStatus.REJECTED)));
        assertEquals(InboxProcessingResult.REJECTED, service.process(event, metadata));
        verifyNoInteractions(notifications, payloads);
    }

    // 9
    @Test
    void inboxPersistenceFailurePropagates() {
        when(inbox.insertIfAbsent(any())).thenThrow(new QueryTimeoutException("db"));
        assertThrows(QueryTimeoutException.class, () -> service.process(event, metadata));
        verifyNoInteractions(notifications, payloads);
    }

    // 10
    @Test
    void notificationPersistenceFailurePropagatesAndInboxIsNotMarkedProcessed() {
        when(inbox.insertIfAbsent(any())).thenReturn(true);
        when(notifications.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("x"));
        assertThrows(DataIntegrityViolationException.class, () -> service.process(event, metadata));
        verify(inbox, never()).markProcessed(any(), any());
        verifyNoInteractions(payloads);
    }

    // 11
    @Test
    void payloadPersistenceFailurePropagatesAndInboxIsNotMarkedProcessed() {
        when(inbox.insertIfAbsent(any())).thenReturn(true);
        when(payloads.saveAndFlush(any())).thenThrow(new QueryTimeoutException("x"));
        assertThrows(QueryTimeoutException.class, () -> service.process(event, metadata));
        verify(inbox, never()).markProcessed(any(), any());
    }

    // 12
    @Test
    void transientErrorIsPropagatedNotConvertedToRejected() {
        when(inbox.insertIfAbsent(any())).thenReturn(true);
        when(inbox.markProcessed(any(), any())).thenThrow(new org.springframework.dao.TransientDataAccessResourceException("x"));
        assertThrows(org.springframework.dao.TransientDataAccessResourceException.class, () -> service.process(event, metadata));
        verifyNoInteractions(rejected);
    }

    @Test
    void inboxRowNotInReceivedStateFailsTheTransaction() {
        when(inbox.insertIfAbsent(any())).thenReturn(true);
        when(inbox.markProcessed(any(), any())).thenReturn(false);
        assertThrows(IllegalStateException.class, () -> service.process(event, metadata));
    }

    // 13, 14, 15
    @Test
    void expiredInvitationCreatesExpiredNotificationWithoutPayload() {
        var expiredFixture = InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), "ana@example.com",
            NOW.minus(Duration.ofHours(49)), Duration.ofHours(48));
        var expired = validator.validate(expiredFixture.json(), null);
        when(inbox.insertIfAbsent(any())).thenReturn(true);

        assertEquals(InboxProcessingResult.PROCESSED, service.process(expired, metadata));

        var notification = ArgumentCaptor.forClass(Notification.class);
        verify(notifications).saveAndFlush(notification.capture());
        assertEquals(NotificationStatus.EXPIRED, notification.getValue().getStatus());
        assertTrue(notification.getValue().isTerminal());
        assertFalse(notification.getValue().isPending(), "it does not become available for sending");
        assertEquals(expiredFixture.event().data().expiresAt(), notification.getValue().getExpiresAt());
        verifyNoInteractions(payloads);
        verify(inbox).markProcessed(any(), eq(NOW));
    }

    @Test
    void invitationExpiringExactlyNowIsExpired() {
        var atLimit = InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), "ana@example.com",
            NOW.minus(Duration.ofHours(48)), Duration.ofHours(48));
        when(inbox.insertIfAbsent(any())).thenReturn(true);
        service.process(validator.validate(atLimit.json(), null), metadata);
        var notification = ArgumentCaptor.forClass(Notification.class);
        verify(notifications).saveAndFlush(notification.capture());
        assertEquals(NotificationStatus.EXPIRED, notification.getValue().getStatus());
    }

    // 16
    @Test
    void unsupportedHandlerIsRejectedBeforeRegisteringAnything() {
        var noHandlers = new InboxEventService(inbox, rejected, List.of(), Clock.fixed(NOW, ZoneOffset.UTC));
        assertFalse(noHandlers.supports("company.invitation.created", 1));
        assertThrows(UnsupportedEventException.class, () -> noHandlers.process(event, metadata));
        verifyNoInteractions(inbox, notifications, payloads);
    }

    @Test
    void duplicateHandlerRegistrationFailsAtStartup() {
        assertThrows(IllegalStateException.class,
            () -> new InboxEventService(inbox, rejected, List.of(handler, handler), Clock.systemUTC()));
    }

    @Test
    void identifiedRejectionRegistersInboxRejectedAndQuarantine() {
        var identified = new com.sanigest.notification.exceptions.InvalidEventException.Identified(fixture.eventId(),
            "company.invitation.created", 1, OCCURRED, "company-service", "COMPANY_INVITATION",
            fixture.invitationId().toString(), event.fingerprint());
        when(inbox.insertIfAbsent(any())).thenReturn(true);

        assertEquals(InboxProcessingResult.REJECTED, service.reject(identified, "ROLE_NOT_INVITABLE", metadata));

        var row = ArgumentCaptor.forClass(InboxEvent.class);
        verify(inbox).insertIfAbsent(row.capture());
        assertEquals(InboxStatus.REJECTED, row.getValue().getStatus());
        assertEquals("ROLE_NOT_INVITABLE", row.getValue().getLastErrorCode());
        verify(rejected).insertIfAbsent(any());
        verifyNoInteractions(notifications, payloads);
    }

    // 17, 19
    @Test
    void collaboratorsAreOnlyLocalPersistenceNoSmtpCryptoOrRemoteClients() {
        Set<Class<?>> allowed = Set.of(InboxEventRepository.class, RejectedKafkaMessageRepository.class, List.class,
            Clock.class, NotificationRepository.class, NotificationPayloadRepository.class, InboxMetrics.class,
            // Only JdbcClient on Notification DB (closes and supersession of invitations).
            com.sanigest.notification.repository.InvitationObsolescenceRepository.class);
        for (Class<?> type : List.of(InboxEventService.class, CompanyInvitationEventHandler.class,
                com.sanigest.notification.messaging.handler.CompanyInvitationClosedEventHandler.class)) {
            for (Constructor<?> constructor : type.getConstructors()) {
                for (Class<?> parameter : constructor.getParameterTypes()) {
                    assertTrue(allowed.contains(parameter), type.getSimpleName() + " depends on " + parameter.getName());
                }
            }
        }
        // The handler touches no encryption API: verified in protectedDataKeepsEncryptedTokenExactlyAndNoPlainToken.
        assertTrue(Arrays.stream(IncomingEventHandler.class.getMethods())
            .noneMatch(method -> method.getName().contains("send")));
    }
}
