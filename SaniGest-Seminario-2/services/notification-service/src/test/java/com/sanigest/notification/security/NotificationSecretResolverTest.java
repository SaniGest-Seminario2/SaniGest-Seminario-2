package com.sanigest.notification.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.notification.config.properties.InvitationDecryptionProperties;
import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.entity.NotificationPayload;
import com.sanigest.notification.enums.failure.DecryptionFailure;
import com.sanigest.notification.enums.status.NotificationStatus;
import com.sanigest.notification.exceptions.InvitationDecryptionException;
import com.sanigest.notification.metrics.InvitationDecryptionMetrics;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;
import com.sanigest.notification.support.ConsumedInvitations;
import com.sanigest.notification.support.ConsumedInvitations.Consumed;
import com.sanigest.notification.support.InvitationEventFixtures;
import com.sanigest.notification.support.InvitationEventFixtures.Fixture;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** §32. Time with {@code Clock.fixed}; without waits. Material produced with Company Service's shared encryption. */
class NotificationSecretResolverTest {

    static final Instant NOW = Instant.parse("2026-12-13T15:00:00Z");
    static final String EMAIL = "ana.perez+ventas@example.com";
    static final JsonMapper JSON = JsonMapper.builder().build();

    SimpleMeterRegistry registry;
    ConfiguredDecryptionKeyProvider keys;
    Fixture fixture;
    Consumed consumed;
    ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        keys = ConfiguredDecryptionKeyProvider.from(new InvitationDecryptionProperties(true,
            InvitationEventFixtures.TEST_KEY_ID, InvitationEventFixtures.TEST_KEY_BASE64, ""));
        fixture = InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), EMAIL, NOW.minusSeconds(60), Duration.ofHours(48));
        consumed = ConsumedInvitations.consume(fixture.json(), NOW);
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(NotificationSecretResolver.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(NotificationSecretResolver.class)).detachAppender(logs);
    }

    // ---------- 1-6: valid case and matches ----------

    @Test
    void tc01ValidNotificationYieldsTheOriginalToken() {
        try (var token = resolve(consumed, Clock.fixed(NOW, java.time.ZoneOffset.UTC), null)) {
            assertEquals(fixture.rawToken(), InvitationTokenDecryptionServiceTest.read(token));
            assertEquals(InvitationEventFixtures.sha256Hex(fixture.rawToken()),
                token.withToken(characters -> InvitationEventFixtures.sha256Hex(new StringBuilder().append(characters)
                    .toString())));
        }
    }

    @Test
    void tc02ReconstructsExactlyTheProducerContext() {
        var material = NotificationSecretResolver.parseProtectedData(consumed.payload().getProtectedData());
        var expected = InvitationEncryptionContext.of(fixture.event());
        assertArrayEquals(expected.toAad(), material.context().toAad());
        assertEquals(fixture.event().protectedToken(), material.token());
    }

    @Test
    void tc03ToTc06MetadataMismatchesAreIntegrityConflicts() {
        assertConflictAfter(notification -> ReflectionTestUtils.setField(notification, "sourceEventId",
            UUID.randomUUID()));
        assertConflictAfter(notification -> ReflectionTestUtils.setField(notification, "referenceId",
            UUID.randomUUID().toString()));
        assertConflictAfter(notification -> ReflectionTestUtils.setField(notification, "companyId", 43L));
        assertConflictAfter(notification -> ReflectionTestUtils.setField(notification, "recipient",
            "otra@example.com"));
        assertConflictAfter(notification -> ReflectionTestUtils.setField(notification, "expiresAt",
            notification.getExpiresAt().plusSeconds(1)));
        assertConflictAfter(notification -> ReflectionTestUtils.setField(notification, "sourceService",
            "user-service"));
    }

    @Test
    void recipientIsComparedInItsCanonicalForm() {
        var upper = InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), "Ana.Perez@Example.com",
            NOW.minusSeconds(60), Duration.ofHours(1));
        var consumed = ConsumedInvitations.consume(upper.json(), NOW);
        assertEquals("ana.perez@example.com", consumed.notification().getRecipient());
        try (var token = resolve(consumed, clock(NOW), null)) {
            assertEquals(upper.rawToken(), InvitationTokenDecryptionServiceTest.read(token));
        }
    }

    // ---------- 7-9: payload and type ----------

    @Test
    void tc07MissingPayloadOrClearedProtectedData() {
        assertFailure(DecryptionFailure.PROTECTED_DATA_MISSING, consumed.notification(), null, clock(NOW), null);
        consumed.payload().clearProtectedData(NOW);
        assertFailure(DecryptionFailure.PROTECTED_DATA_MISSING, consumed.notification(), consumed.payload(), clock(NOW), null);
    }

    @Test
    void tc08Tc09UnsupportedTypeOrChannelIsNotEligible() {
        // Today only COMPANY_INVITATION and EMAIL exist: another type/channel is simulated with a missing value in the snapshot.
        var notification = consumed.notification();
        var base = snapshot(notification, consumed.payload());
        var noType = new NotificationSecretResolver.Snapshot(base.notificationId(), base.sourceEventId(), base.sourceService(),
            base.companyId(), base.referenceId(), null, base.channel(), base.recipient(), base.status(), null,
            base.expiresAt(), base.payloadNotificationId(), base.payloadVersion(), base.templateData(), base.protectedData());
        var noChannel = new NotificationSecretResolver.Snapshot(base.notificationId(), base.sourceEventId(), base.sourceService(),
            base.companyId(), base.referenceId(), base.type(), null, base.recipient(), base.status(), null,
            base.expiresAt(), base.payloadNotificationId(), base.payloadVersion(), base.templateData(), base.protectedData());
        for (var snapshot : new NotificationSecretResolver.Snapshot[] {noType, noChannel}) {
            var exception = assertThrows(InvitationDecryptionException.class,
                () -> NotificationSecretResolver.verify(snapshot, null, NOW));
            assertEquals(DecryptionFailure.NOTIFICATION_NOT_ELIGIBLE, exception.failure());
        }
    }

    // ---------- 10-13: validity and statuses ----------

    @Test
    void tc10Tc11ExpiredIncludingExactlyAtExpiresAt() {
        Instant expiresAt = consumed.notification().getExpiresAt();
        assertFailure(DecryptionFailure.INVITATION_EXPIRED, consumed.notification(), consumed.payload(), clock(expiresAt), null);
        assertFailure(DecryptionFailure.INVITATION_EXPIRED, consumed.notification(), consumed.payload(), clock(expiresAt.plusSeconds(1)), null);
        try (var token = resolve(consumed, clock(expiresAt.minusNanos(1000)), null)) {
            assertFalse(token.closed(), "one microsecond earlier it is still valid");
        }
    }

    @Test
    void tc12Tc13TerminalStatesNeverDecrypt() {
        for (NotificationStatus status : new NotificationStatus[] {NotificationStatus.SENT, NotificationStatus.CANCELLED,
            NotificationStatus.EXPIRED, NotificationStatus.FAILED}) {
            var consumed = ConsumedInvitations.consume(fixture.json(), NOW);
            ReflectionTestUtils.setField(consumed.notification(), "status", status);
            assertFailure(DecryptionFailure.NOTIFICATION_NOT_ELIGIBLE, consumed.notification(), consumed.payload(),
                clock(NOW), null);
        }
        var cancelled = ConsumedInvitations.consume(fixture.json(), NOW);
        cancelled.notification().cancel(NOW);
        assertFailure(DecryptionFailure.NOTIFICATION_NOT_ELIGIBLE, cancelled.notification(), cancelled.payload(), clock(NOW), null);
    }

    @Test
    void processingRequiresTheMatchingClaimAndPendingRequiresNone() {
        UUID claim = UUID.randomUUID();
        assertFailure(DecryptionFailure.NOTIFICATION_NOT_ELIGIBLE, consumed.notification(), consumed.payload(), clock(NOW), claim);

        ReflectionTestUtils.setField(consumed.notification(), "status", NotificationStatus.PROCESSING);
        ReflectionTestUtils.setField(consumed.notification(), "claimId", claim);
        assertFailure(DecryptionFailure.NOTIFICATION_NOT_ELIGIBLE, consumed.notification(), consumed.payload(), clock(NOW), null);
        assertFailure(DecryptionFailure.NOTIFICATION_NOT_ELIGIBLE, consumed.notification(), consumed.payload(), clock(NOW), UUID.randomUUID());
        try (var token = resolve(consumed, clock(NOW), claim)) {
            assertEquals(fixture.rawToken(), InvitationTokenDecryptionServiceTest.read(token));
        }
    }

    @Test
    void unknownNotificationIsReported() {
        var repos = ConsumedInvitations.repositories(null, null);
        var resolver = SecurityTestAccess.resolver(repos.notifications(), repos.payloads(),
            ConsumedInvitations.decryption(keys, registry), clock(NOW));
        var exception = assertThrows(InvitationDecryptionException.class,
            () -> resolver.resolveInvitationToken(UUID.randomUUID(), null));
        assertEquals(DecryptionFailure.NOTIFICATION_NOT_FOUND, exception.failure());
    }

    // ---------- 14-17: someone else's payload, invalid material, key, authentication ----------

    @Test
    void tc14PayloadOfAnotherNotificationIsRejected() {
        var other = InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), "otro@example.com",
            NOW.minusSeconds(60), Duration.ofHours(48));
        var otherConsumed = ConsumedInvitations.consume(other.json(), NOW);
        var notification = consumed.notification();

        // Another notification's material and template under this one's id.
        var swapped = NotificationPayload.create(notification.getId(), otherConsumed.payload().getTemplateData(),
            otherConsumed.payload().getProtectedData(), NOW);
        assertFailure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT, notification, swapped, clock(NOW), null);

        // Only another one's encrypted material (own template).
        var onlyCipher = NotificationPayload.create(notification.getId(), consumed.payload().getTemplateData(),
            otherConsumed.payload().getProtectedData(), NOW);
        assertFailure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT, notification, onlyCipher, clock(NOW), null);

        // Payload row that belongs to another notification.
        assertFailure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT, notification, otherConsumed.payload(), clock(NOW),
            null);

        // Template that does not correspond to the protected invitation.
        var template = mutate(consumed.payload().getTemplateData(), node -> node.put("role", "ADMIN"));
        var badTemplate = NotificationPayload.create(notification.getId(), template,
            consumed.payload().getProtectedData(), NOW);
        assertFailure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT, notification, badTemplate, clock(NOW), null);
    }

    @Test
    void tc15InvalidOrIncompatibleProtectedMaterial() {
        assertProtected(DecryptionFailure.INVALID_NONCE, node -> token(node).put("nonce", "%%%"));
        assertProtected(DecryptionFailure.UNSUPPORTED_ENCRYPTION_ALGORITHM,
            node -> token(node).put("algorithm", "AES-128-CBC"));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD,
            node -> node.put("format", "company-invitation-token.v0"));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD, node -> aad(node).put("version", "v2"));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD, node -> aad(node).remove("expiresAt"));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD, node -> aad(node).remove("eventId"));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD, node -> node.remove("aad"));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD,
            node -> aad(node).put("eventId", aad(node).get("eventId").stringValue().toUpperCase()));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD,
            node -> aad(node).put("expiresAt", aad(node).get("expiresAt").stringValue().replace("Z", "+00:00")));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD, node -> aad(node).put("companyId", "42"));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD, node -> aad(node).put("eventVersion", 2));
        // A payload with a version other than the current format.
        var notification = consumed.notification();
        var payload = NotificationPayload.create(notification.getId(), consumed.payload().getTemplateData(),
            consumed.payload().getProtectedData(), NOW);
        ReflectionTestUtils.setField(payload, "payloadVersion", 2);
        assertFailure(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD, notification, payload, clock(NOW), null);
    }

    @Test
    void tc16KeyNotAvailable() {
        keys = ConfiguredDecryptionKeyProvider.from(new InvitationDecryptionProperties(false, null, null, null));
        assertFailure(DecryptionFailure.KEY_PROVIDER_UNAVAILABLE, consumed.notification(), consumed.payload(), clock(NOW), null);
        keys = ConfiguredDecryptionKeyProvider.from(new InvitationDecryptionProperties(true, "otra-clave",
            InvitationEventFixtures.TEST_KEY_BASE64, ""));
        var exception = assertFailure(DecryptionFailure.DECRYPTION_KEY_NOT_FOUND, consumed.notification(),
            consumed.payload(), clock(NOW), null);
        assertTrue(exception.retryable());
    }

    @Test
    void tc17AuthenticatedValueChangedConsistentlyStillFailsTheTag() {
        // role is not in Notification: it is changed in aad and template at once; the consistency passes, GCM does not.
        var notification = consumed.notification();
        var protectedData = mutate(consumed.payload().getProtectedData(), node -> aad(node).put("role", "ADMIN"));
        var template = mutate(consumed.payload().getTemplateData(), node -> node.put("role", "ADMIN"));
        var forged = NotificationPayload.create(notification.getId(), template, protectedData, NOW);
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG, notification, forged, clock(NOW), null);

        var tampered = NotificationPayload.create(notification.getId(), consumed.payload().getTemplateData(),
            mutate(consumed.payload().getProtectedData(),
                node -> token(node).put("ciphertext", flip(token(node).get("ciphertext").stringValue()))), NOW);
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG, notification, tampered, clock(NOW), null);
    }

    // ---------- 18-22: without side effects ----------

    @Test
    void tc18ToTc22OnlyReadsAndNeverPersistsSendsOrTouchesOtherServices() {
        var notification = consumed.notification();
        var payload = consumed.payload();
        var repos = ConsumedInvitations.repositories(notification, payload);
        var resolver = SecurityTestAccess.resolver(repos.notifications(), repos.payloads(),
            ConsumedInvitations.decryption(keys, registry), clock(NOW));
        String protectedBefore = payload.getProtectedData();
        NotificationStatus statusBefore = notification.getStatus();

        try (var token = resolver.resolveInvitationToken(notification.getId(), null)) {
            assertNotNull(token);
        }

        verify(repos.notifications()).findById(notification.getId());
        verify(repos.payloads()).findById(notification.getId());
        verifyNoMoreInteractions(repos.notifications(), repos.payloads());
        assertEquals(statusBefore, notification.getStatus());
        assertEquals(protectedBefore, payload.getProtectedData());
        assertFalse(payload.getTemplateData().contains(fixture.rawToken()));
        assertFalse(payload.getProtectedData().contains(fixture.rawToken()));

        // Production dependencies: only local repositories, transaction, decryption and clock. Without SMTP,
        // Kafka, Company/User Service clients or access to other databases.
        var ctor = Arrays.stream(NotificationSecretResolver.class.getConstructors()).findFirst().orElseThrow();
        assertEquals(Set.of(NotificationRepository.class, NotificationPayloadRepository.class, PlatformTransactionManager.class,
            InvitationTokenDecryptionService.class, Clock.class), Set.of(ctor.getParameterTypes()));
        assertEquals(Set.of(DecryptionKeyProvider.class, InvitationDecryptionMetrics.class),
            Set.of(InvitationTokenDecryptionService.class.getConstructors()[0].getParameterTypes()));
    }

    @Test
    void failureLogsCarryOnlyTechnicalIdentifiers() {
        var notification = consumed.notification();
        var tampered = NotificationPayload.create(notification.getId(), consumed.payload().getTemplateData(),
            mutate(consumed.payload().getProtectedData(),
                node -> token(node).put("ciphertext", flip(token(node).get("ciphertext").stringValue()))), NOW);
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG, notification, tampered, clock(NOW), null);

        assertEquals(1, logs.list.size());
        String line = logs.list.getFirst().getFormattedMessage();
        assertTrue(line.contains(notification.getId().toString()));
        assertTrue(line.contains(fixture.eventId().toString()));
        assertTrue(line.contains("INVALID_AUTHENTICATION_TAG"));
        var encryptedInvitationToken = fixture.event().protectedToken();
        for (String sensitive : new String[] {EMAIL, fixture.rawToken(), encryptedInvitationToken.ciphertext(),
            encryptedInvitationToken.nonce(),
            InvitationEventFixtures.TEST_KEY_BASE64, "Comercial del Caribe"}) {
            assertFalse(line.contains(sensitive), "sensitive data in log");
        }
        assertNull(logs.list.getFirst().getThrowableProxy(), "no stack trace in the log");
    }

    // ---------- helpers ----------

    private DecryptedInvitationToken resolve(Consumed consumed, Clock clock, UUID claimId) {
        var repos = ConsumedInvitations.repositories(consumed.notification(), consumed.payload());
        return SecurityTestAccess.resolver(repos.notifications(), repos.payloads(),
            ConsumedInvitations.decryption(keys, registry), clock)
            .resolveInvitationToken(consumed.notification().getId(), claimId);
    }

    private InvitationDecryptionException assertFailure(DecryptionFailure expected, Notification notification,
        NotificationPayload payload,
                                                        Clock clock, UUID claimId) {
        var repos = ConsumedInvitations.repositories(notification, payload);
        var resolver = SecurityTestAccess.resolver(repos.notifications(), repos.payloads(),
            ConsumedInvitations.decryption(keys, registry), clock);
        var exception = assertThrows(InvitationDecryptionException.class,
            () -> resolver.resolveInvitationToken(notification.getId(), claimId));
        assertEquals(expected, exception.failure());
        return exception;
    }

    private void assertConflictAfter(Consumer<Notification> change) {
        var consumed = ConsumedInvitations.consume(fixture.json(), NOW);
        change.accept(consumed.notification());
        assertFailure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT, consumed.notification(), consumed.payload(),
            clock(NOW), null);
    }

    private void assertProtected(DecryptionFailure expected, Consumer<ObjectNode> change) {
        var notification = consumed.notification();
        var payload = NotificationPayload.create(notification.getId(), consumed.payload().getTemplateData(),
            mutate(consumed.payload().getProtectedData(), change), NOW);
        assertFailure(expected, notification, payload, clock(NOW), null);
    }

    private static NotificationSecretResolver.Snapshot snapshot(Notification notification,
        NotificationPayload payload) {
        return new NotificationSecretResolver.Snapshot(notification.getId(), notification.getSourceEventId(),
            notification.getSourceService(), notification.getCompanyId(),
            notification.getReferenceId(), notification.getType(), notification.getChannel(),
            notification.getRecipient(), notification.getStatus(), notification.getClaimId(),
            notification.getExpiresAt(),
            payload.getNotificationId(), payload.getPayloadVersion(), payload.getTemplateData(),
            payload.getProtectedData());
    }

    private static String mutate(String json, Consumer<ObjectNode> change) {
        ObjectNode root = (ObjectNode) JSON.readTree(json);
        change.accept(root);
        return JSON.writeValueAsString(root);
    }

    private static ObjectNode token(ObjectNode root) {
        return (ObjectNode) root.get("token");
    }

    private static ObjectNode aad(ObjectNode root) {
        return (ObjectNode) root.get("aad");
    }

    private static String flip(String base64) {
        byte[] bytes = java.util.Base64.getDecoder().decode(base64);
        bytes[0] ^= 1;
        return java.util.Base64.getEncoder().encodeToString(bytes);
    }

    private static Clock clock(Instant now) {
        return ConsumedInvitations.fixed(now);
    }
}
