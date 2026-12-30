package com.sanigest.notification.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.notification.config.InvitationDecryptionProperties;
import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.entity.NotificationPayload;
import com.sanigest.notification.enums.NotificationStatus;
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
import com.sanigest.notification.enums.DecryptionFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;
import com.sanigest.notification.metrics.InvitationDecryptionMetrics;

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
                token.withToken(c -> InvitationEventFixtures.sha256Hex(new StringBuilder().append(c).toString())));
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
        assertConflictAfter(n -> ReflectionTestUtils.setField(n, "sourceEventId", UUID.randomUUID()));
        assertConflictAfter(n -> ReflectionTestUtils.setField(n, "referenceId", UUID.randomUUID().toString()));
        assertConflictAfter(n -> ReflectionTestUtils.setField(n, "companyId", 43L));
        assertConflictAfter(n -> ReflectionTestUtils.setField(n, "recipient", "otra@example.com"));
        assertConflictAfter(n -> ReflectionTestUtils.setField(n, "expiresAt", n.getExpiresAt().plusSeconds(1)));
        assertConflictAfter(n -> ReflectionTestUtils.setField(n, "sourceService", "user-service"));
    }

    @Test
    void recipientIsComparedInItsCanonicalForm() {
        var upper = InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), "Ana.Perez@Example.com",
            NOW.minusSeconds(60), Duration.ofHours(1));
        var c = ConsumedInvitations.consume(upper.json(), NOW);
        assertEquals("ana.perez@example.com", c.notification().getRecipient());
        try (var token = resolve(c, clock(NOW), null)) {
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
        var n = consumed.notification();
        var base = snapshot(n, consumed.payload());
        var noType = new NotificationSecretResolver.Snapshot(base.notificationId(), base.sourceEventId(), base.sourceService(),
            base.companyId(), base.referenceId(), null, base.channel(), base.recipient(), base.status(), null,
            base.expiresAt(), base.payloadNotificationId(), base.payloadVersion(), base.templateData(), base.protectedData());
        var noChannel = new NotificationSecretResolver.Snapshot(base.notificationId(), base.sourceEventId(), base.sourceService(),
            base.companyId(), base.referenceId(), base.type(), null, base.recipient(), base.status(), null,
            base.expiresAt(), base.payloadNotificationId(), base.payloadVersion(), base.templateData(), base.protectedData());
        for (var s : new NotificationSecretResolver.Snapshot[] {noType, noChannel}) {
            var e = assertThrows(InvitationDecryptionException.class, () -> NotificationSecretResolver.verify(s, null, NOW));
            assertEquals(DecryptionFailure.NOTIFICATION_NOT_ELIGIBLE, e.failure());
        }
    }

    // ---------- 10-13: validity and statuses ----------

    @Test
    void tc10Tc11ExpiredIncludingExactlyAtExpiresAt() {
        Instant expiresAt = consumed.notification().getExpiresAt();
        assertFailure(DecryptionFailure.INVITATION_EXPIRED, consumed.notification(), consumed.payload(), clock(expiresAt), null);
        assertFailure(DecryptionFailure.INVITATION_EXPIRED, consumed.notification(), consumed.payload(), clock(expiresAt.plusSeconds(1)), null);
        try (var t = resolve(consumed, clock(expiresAt.minusNanos(1000)), null)) {
            assertFalse(t.closed(), "one microsecond earlier it is still valid");
        }
    }

    @Test
    void tc12Tc13TerminalStatesNeverDecrypt() {
        for (NotificationStatus status : new NotificationStatus[] {NotificationStatus.SENT, NotificationStatus.CANCELLED,
            NotificationStatus.EXPIRED, NotificationStatus.FAILED}) {
            var c = ConsumedInvitations.consume(fixture.json(), NOW);
            ReflectionTestUtils.setField(c.notification(), "status", status);
            assertFailure(DecryptionFailure.NOTIFICATION_NOT_ELIGIBLE, c.notification(), c.payload(), clock(NOW), null);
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
        try (var t = resolve(consumed, clock(NOW), claim)) {
            assertEquals(fixture.rawToken(), InvitationTokenDecryptionServiceTest.read(t));
        }
    }

    @Test
    void unknownNotificationIsReported() {
        var repos = ConsumedInvitations.repositories(null, null);
        var resolver = SecurityTestAccess.resolver(repos.notifications(), repos.payloads(),
            ConsumedInvitations.decryption(keys, registry), clock(NOW));
        var e = assertThrows(InvitationDecryptionException.class, () -> resolver.resolveInvitationToken(UUID.randomUUID(), null));
        assertEquals(DecryptionFailure.NOTIFICATION_NOT_FOUND, e.failure());
    }

    // ---------- 14-17: someone else's payload, invalid material, key, authentication ----------

    @Test
    void tc14PayloadOfAnotherNotificationIsRejected() {
        var other = InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), "otro@example.com",
            NOW.minusSeconds(60), Duration.ofHours(48));
        var otherConsumed = ConsumedInvitations.consume(other.json(), NOW);
        var n = consumed.notification();

        // Another notification's material and template under this one's id.
        var swapped = NotificationPayload.create(n.getId(), otherConsumed.payload().getTemplateData(),
            otherConsumed.payload().getProtectedData(), NOW);
        assertFailure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT, n, swapped, clock(NOW), null);

        // Only another one's encrypted material (own template).
        var onlyCipher = NotificationPayload.create(n.getId(), consumed.payload().getTemplateData(),
            otherConsumed.payload().getProtectedData(), NOW);
        assertFailure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT, n, onlyCipher, clock(NOW), null);

        // Payload row that belongs to another notification.
        assertFailure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT, n, otherConsumed.payload(), clock(NOW), null);

        // Template that does not correspond to the protected invitation.
        var template = mutate(consumed.payload().getTemplateData(), t -> t.put("role", "ADMIN"));
        var badTemplate = NotificationPayload.create(n.getId(), template, consumed.payload().getProtectedData(), NOW);
        assertFailure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT, n, badTemplate, clock(NOW), null);
    }

    @Test
    void tc15InvalidOrIncompatibleProtectedMaterial() {
        assertProtected(DecryptionFailure.INVALID_NONCE, p -> token(p).put("nonce", "%%%"));
        assertProtected(DecryptionFailure.UNSUPPORTED_ENCRYPTION_ALGORITHM, p -> token(p).put("algorithm", "AES-128-CBC"));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD, p -> p.put("format", "company-invitation-token.v0"));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD, p -> aad(p).put("version", "v2"));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD, p -> aad(p).remove("expiresAt"));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD, p -> aad(p).remove("eventId"));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD, p -> p.remove("aad"));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD,
            p -> aad(p).put("eventId", aad(p).get("eventId").stringValue().toUpperCase()));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD,
            p -> aad(p).put("expiresAt", aad(p).get("expiresAt").stringValue().replace("Z", "+00:00")));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD, p -> aad(p).put("companyId", "42"));
        assertProtected(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD, p -> aad(p).put("eventVersion", 2));
        // A payload with a version other than the current format.
        var n = consumed.notification();
        var payload = NotificationPayload.create(n.getId(), consumed.payload().getTemplateData(), consumed.payload().getProtectedData(), NOW);
        ReflectionTestUtils.setField(payload, "payloadVersion", 2);
        assertFailure(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD, n, payload, clock(NOW), null);
    }

    @Test
    void tc16KeyNotAvailable() {
        keys = ConfiguredDecryptionKeyProvider.from(new InvitationDecryptionProperties(false, null, null, null));
        assertFailure(DecryptionFailure.KEY_PROVIDER_UNAVAILABLE, consumed.notification(), consumed.payload(), clock(NOW), null);
        keys = ConfiguredDecryptionKeyProvider.from(new InvitationDecryptionProperties(true, "otra-clave",
            InvitationEventFixtures.TEST_KEY_BASE64, ""));
        var e = assertFailure(DecryptionFailure.DECRYPTION_KEY_NOT_FOUND, consumed.notification(), consumed.payload(), clock(NOW), null);
        assertTrue(e.retryable());
    }

    @Test
    void tc17AuthenticatedValueChangedConsistentlyStillFailsTheTag() {
        // role is not in Notification: it is changed in aad and template at once; the consistency passes, GCM does not.
        var n = consumed.notification();
        var protectedData = mutate(consumed.payload().getProtectedData(), p -> aad(p).put("role", "ADMIN"));
        var template = mutate(consumed.payload().getTemplateData(), t -> t.put("role", "ADMIN"));
        var forged = NotificationPayload.create(n.getId(), template, protectedData, NOW);
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG, n, forged, clock(NOW), null);

        var tampered = NotificationPayload.create(n.getId(), consumed.payload().getTemplateData(),
            mutate(consumed.payload().getProtectedData(), p -> token(p).put("ciphertext", flip(token(p).get("ciphertext").stringValue()))), NOW);
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG, n, tampered, clock(NOW), null);
    }

    // ---------- 18-22: without side effects ----------

    @Test
    void tc18ToTc22OnlyReadsAndNeverPersistsSendsOrTouchesOtherServices() {
        var n = consumed.notification();
        var p = consumed.payload();
        var repos = ConsumedInvitations.repositories(n, p);
        var resolver = SecurityTestAccess.resolver(repos.notifications(), repos.payloads(),
            ConsumedInvitations.decryption(keys, registry), clock(NOW));
        String protectedBefore = p.getProtectedData();
        NotificationStatus statusBefore = n.getStatus();

        try (var token = resolver.resolveInvitationToken(n.getId(), null)) {
            assertNotNull(token);
        }

        verify(repos.notifications()).findById(n.getId());
        verify(repos.payloads()).findById(n.getId());
        verifyNoMoreInteractions(repos.notifications(), repos.payloads());
        assertEquals(statusBefore, n.getStatus());
        assertEquals(protectedBefore, p.getProtectedData());
        assertFalse(p.getTemplateData().contains(fixture.rawToken()));
        assertFalse(p.getProtectedData().contains(fixture.rawToken()));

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
        var n = consumed.notification();
        var tampered = NotificationPayload.create(n.getId(), consumed.payload().getTemplateData(),
            mutate(consumed.payload().getProtectedData(), p -> token(p).put("ciphertext", flip(token(p).get("ciphertext").stringValue()))), NOW);
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG, n, tampered, clock(NOW), null);

        assertEquals(1, logs.list.size());
        String line = logs.list.getFirst().getFormattedMessage();
        assertTrue(line.contains(n.getId().toString()));
        assertTrue(line.contains(fixture.eventId().toString()));
        assertTrue(line.contains("INVALID_AUTHENTICATION_TAG"));
        var t = fixture.event().protectedToken();
        for (String sensitive : new String[] {EMAIL, fixture.rawToken(), t.ciphertext(), t.nonce(),
            InvitationEventFixtures.TEST_KEY_BASE64, "Comercial del Caribe"}) {
            assertFalse(line.contains(sensitive), "sensitive data in log");
        }
        assertNull(logs.list.getFirst().getThrowableProxy(), "no stack trace in the log");
    }

    // ---------- helpers ----------

    private DecryptedInvitationToken resolve(Consumed c, Clock clock, UUID claimId) {
        var repos = ConsumedInvitations.repositories(c.notification(), c.payload());
        return SecurityTestAccess.resolver(repos.notifications(), repos.payloads(),
            ConsumedInvitations.decryption(keys, registry), clock).resolveInvitationToken(c.notification().getId(), claimId);
    }

    private InvitationDecryptionException assertFailure(DecryptionFailure expected, Notification n, NotificationPayload p,
                                                        Clock clock, UUID claimId) {
        var repos = ConsumedInvitations.repositories(n, p);
        var resolver = SecurityTestAccess.resolver(repos.notifications(), repos.payloads(),
            ConsumedInvitations.decryption(keys, registry), clock);
        var e = assertThrows(InvitationDecryptionException.class, () -> resolver.resolveInvitationToken(n.getId(), claimId));
        assertEquals(expected, e.failure());
        return e;
    }

    private void assertConflictAfter(Consumer<Notification> change) {
        var c = ConsumedInvitations.consume(fixture.json(), NOW);
        change.accept(c.notification());
        assertFailure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT, c.notification(), c.payload(), clock(NOW), null);
    }

    private void assertProtected(DecryptionFailure expected, Consumer<ObjectNode> change) {
        var n = consumed.notification();
        var payload = NotificationPayload.create(n.getId(), consumed.payload().getTemplateData(),
            mutate(consumed.payload().getProtectedData(), change), NOW);
        assertFailure(expected, n, payload, clock(NOW), null);
    }

    private static NotificationSecretResolver.Snapshot snapshot(Notification n, NotificationPayload p) {
        return new NotificationSecretResolver.Snapshot(n.getId(), n.getSourceEventId(), n.getSourceService(), n.getCompanyId(),
            n.getReferenceId(), n.getType(), n.getChannel(), n.getRecipient(), n.getStatus(), n.getClaimId(), n.getExpiresAt(),
            p.getNotificationId(), p.getPayloadVersion(), p.getTemplateData(), p.getProtectedData());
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
