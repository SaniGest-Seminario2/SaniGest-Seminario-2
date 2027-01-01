package com.sanigest.notification.messaging.validation;

import static com.sanigest.notification.support.InvitationEventFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.support.InvitationEventFixtures;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.databind.node.ObjectNode;

/** Validation of the {@code company.invitation.created} v1 contract and fingerprint. Without Spring or external services. */
class EventValidatorTest {

    static final Instant OCCURRED = Instant.parse("2026-12-13T20:00:00.123456Z");

    private final EventValidator validator = new EventValidator(EventValidator.DEFAULT_MAX_MESSAGE_BYTES);
    private final InvitationEventFixtures.Fixture fixture = valid(OCCURRED);

    private InvalidEventException rejected(Consumer<ObjectNode> change) {
        return assertThrows(InvalidEventException.class,
            () -> validator.validate(mutate(fixture.json(), change), null));
    }

    // 1
    @Test
    void acceptsValidEventAndReusesSharedContract() {
        var validatedEvent = validator.validate(fixture.json(), fixture.eventId().toString());
        assertEquals(fixture.eventId(), validatedEvent.eventId());
        assertEquals("company.invitation.created", validatedEvent.eventType());
        assertEquals(1, validatedEvent.eventVersion());
        assertEquals("company-service", validatedEvent.sourceService());
        assertEquals(fixture.invitationId().toString(), validatedEvent.aggregateId());
        assertEquals(64, validatedEvent.fingerprint().length());
        var event = assertInstanceOf(CompanyInvitationCreatedEvent.class, validatedEvent.payload());
        assertEquals(fixture.event(), event, "same contract, same values");
        assertFalse(validatedEvent.toString().contains("ana@example.com"));
    }

    // 2
    @ParameterizedTest
    @ValueSource(strings = {"{", "not json", "{\"eventId\":1}{\"x\":2}", "{\"a\":1,\"a\":2}"})
    void rejectsMalformedJsonWithoutIdentity(String json) {
        var exception = assertThrows(InvalidEventException.class, () -> validator.validate(json, null));
        assertEquals("MALFORMED_JSON", exception.code());
        assertNull(exception.eventId());
        assertNull(exception.identified());
    }

    @Test
    void rejectsEmptyAndNonObjectMessages() {
        assertEquals("MESSAGE_EMPTY", assertThrows(InvalidEventException.class, () -> validator.validate(null, null)).code());
        assertEquals("MESSAGE_EMPTY", assertThrows(InvalidEventException.class, () -> validator.validate("", null)).code());
        assertEquals("NOT_A_JSON_OBJECT", assertThrows(InvalidEventException.class, () -> validator.validate("[1,2]", null)).code());
    }

    // 3
    @Test
    void rejectsMissingEventId() {
        var exception = rejected(root -> root.remove("eventId"));
        assertEquals("MISSING_FIELD:eventId", exception.code());
        assertNull(exception.eventId());
    }

    // 4
    @ParameterizedTest
    @ValueSource(strings = {"abc", "1-1-1-1-1", "7f1c2a4e0b7d4a519a0e3a5c1f0d9b21"})
    void rejectsInvalidEventId(String id) {
        assertEquals("INVALID_EVENT_ID", rejected(root -> root.put("eventId", id)).code());
        assertEquals("INVALID_EVENT_ID", rejected(root -> root.put("eventId", 123)).code());
    }

    @Test
    void rejectsHeaderThatDoesNotMatchEventId() {
        var exception = assertThrows(InvalidEventException.class,
            () -> validator.validate(fixture.json(), UUID.randomUUID().toString()));
        assertEquals("EVENT_ID_HEADER_MISMATCH", exception.code());
        assertEquals(fixture.eventId(), exception.eventId());
    }

    // 5
    @Test
    void rejectsUnknownEventTypeKeepingEventId() {
        var exception = rejected(root -> root.put("eventType", "company.invitation.revoked"));
        assertEquals("UNSUPPORTED_EVENT_TYPE", exception.code());
        assertEquals(fixture.eventId(), exception.eventId());
        assertNull(exception.identified(), "an unknown type is not identifiable for the Inbox");
    }

    // 6
    @Test
    void rejectsUnsupportedVersion() {
        assertEquals("UNSUPPORTED_EVENT_VERSION", rejected(root -> root.put("eventVersion", 2)).code());
        assertEquals("INVALID_FIELD:eventVersion", rejected(root -> root.put("eventVersion", "1")).code());
        assertEquals("INVALID_FIELD:eventVersion", rejected(root -> root.put("eventVersion", 1.5)).code());
    }

    // 7
    @Test
    void rejectsInvalidAggregate() {
        assertEquals("INVALID_FIELD:aggregateId", rejected(root -> root.put("aggregateId", 5)).code());
        var exception = rejected(root -> root.put("aggregateType", "COMPANY"));
        assertEquals("INVALID_AGGREGATE_TYPE", exception.code());
        assertNotNull(exception.identified(), "semantic rule: identifiable");
    }

    // 8
    @Test
    void rejectsAggregateIdThatDoesNotMatchInvitationId() {
        var exception = rejected(root -> root.put("aggregateId", UUID.randomUUID().toString()));
        assertEquals("AGGREGATE_ID_MISMATCH", exception.code());
        assertEquals(fixture.eventId(), exception.identified().eventId());
        assertEquals(64, exception.identified().fingerprint().length());
    }

    // 9
    @Test
    void rejectsInvalidCompanyId() {
        assertEquals("INVALID_COMPANY_ID", rejected(root -> data(root).put("companyId", 0)).code());
        assertEquals("INVALID_COMPANY_ID", rejected(root -> data(root).put("companyId", -5)).code());
        assertEquals("INVALID_FIELD:data.companyId", rejected(root -> data(root).put("companyId", "42")).code());
        assertEquals("INVALID_FIELD:data.companyId", rejected(root -> data(root).put("companyId", 4.2)).code());
        assertEquals("INVALID_COMPANY_NAME", rejected(root -> data(root).put("companyName", " ")).code());
        assertEquals("INVALID_COMPANY_NAME", rejected(root -> data(root).put("companyName", "x".repeat(151))).code());
    }

    // 10
    @ParameterizedTest
    @ValueSource(strings = {"ana", "ana@example", "ana perez@example.com", ""})
    void rejectsInvalidRecipientWithoutLeakingIt(String email) {
        var exception = rejected(root -> data(root).put("recipientEmail", email));
        assertEquals("INVALID_RECIPIENT", exception.code());
        if (!email.isEmpty()) assertFalse(exception.getMessage().contains(email));
    }

    // 11
    @Test
    void rejectsOwnerAndUnknownRoles() {
        assertEquals("ROLE_NOT_INVITABLE", rejected(root -> data(root).put("role", "OWNER")).code());
        assertEquals("ROLE_NOT_INVITABLE", rejected(root -> data(root).put("role", "SUPERUSER")).code());
        assertEquals("ROLE_NOT_INVITABLE", rejected(root -> data(root).put("role", "cashier")).code());
    }

    // 12
    @Test
    void rejectsInvalidExpiration() {
        assertEquals("INVALID_EXPIRATION", rejected(root -> data(root).put("expiresAt", "2026-12-13T20:00:00.123456Z")).code());
        assertEquals("INVALID_EXPIRATION", rejected(root -> data(root).put("expiresAt", "2026-12-01T00:00:00Z")).code());
        assertEquals("INVALID_FIELD:data.expiresAt", rejected(root -> data(root).put("expiresAt", "mañana")).code());
        assertEquals("INVALID_FIELD:data.expiresAt", rejected(root -> data(root).put("expiresAt", 1_800_000_000)).code());
        assertEquals("MISSING_FIELD:data.expiresAt", rejected(root -> data(root).remove("expiresAt")).code());
    }

    // 13
    @Test
    void rejectsMissingProtectedToken() {
        assertEquals("MISSING_FIELD:protectedToken", rejected(root -> root.remove("protectedToken")).code());
        assertEquals("INVALID_FIELD:protectedToken", rejected(root -> root.put("protectedToken", "x")).code());
    }

    // 14
    @Test
    void rejectsUnsupportedAlgorithm() {
        assertEquals("UNSUPPORTED_ALGORITHM", rejected(root -> token(root).put("algorithm", "AES-128-CBC")).code());
    }

    // 15
    @Test
    void rejectsMissingOrInvalidKeyId() {
        assertEquals("MISSING_FIELD:protectedToken.keyId", rejected(root -> token(root).remove("keyId")).code());
        assertEquals("INVALID_KEY_ID", rejected(root -> token(root).put("keyId", "")).code());
        assertEquals("INVALID_KEY_ID", rejected(root -> token(root).put("keyId", "key id")).code());
    }

    // 16
    @Test
    void rejectsInvalidNonce() {
        assertEquals("INVALID_NONCE", rejected(root -> token(root).put("nonce", "AAAA")).code(), "3 bytes");
        assertEquals("INVALID_NONCE", rejected(root -> token(root).put("nonce", "not base64!!")).code());
        assertEquals("INVALID_NONCE", rejected(root -> token(root).put("nonce", "AAAAAAAAAAAAAAAAAAAAAAAA")).code(), "18 bytes");
        assertEquals("INVALID_NONCE", rejected(root -> token(root).put("nonce", "AAAAAAAAAAAAAAA=")).code(), "not canonical");
    }

    // 17
    @Test
    void rejectsInvalidCiphertext() {
        assertEquals("INVALID_CIPHERTEXT", rejected(root -> token(root).put("ciphertext", "AAAA")).code(), "shorter than the tag");
        assertEquals("INVALID_CIPHERTEXT", rejected(root -> token(root).put("ciphertext", "%%%")).code());
        String original = fixture.event().protectedToken().ciphertext();
        assertEquals("INVALID_CIPHERTEXT", rejected(root -> token(root).put("ciphertext", original + "\n")).code(),
            "non-canonical Base64");
    }

    // 18
    @Test
    void rejectsOversizedMessages() {
        String big = mutate(fixture.json(), root -> data(root).put("companyName", "x".repeat(20_000)));
        assertEquals("MESSAGE_TOO_LARGE", assertThrows(InvalidEventException.class, () -> validator.validate(big, null)).code());
        String deep = "{\"a\":".repeat(20) + "1" + "}".repeat(20);
        assertEquals("MESSAGE_LIMITS_EXCEEDED", assertThrows(InvalidEventException.class, () -> validator.validate(deep, null)).code());
        assertEquals("INVALID_FIELD:data.companyName",
            rejected(root -> data(root).put("companyName", "x".repeat(1001))).code());
    }

    @Test
    void ignoresPolymorphicTypeHintsAndUnknownFields() {
        var validatedEvent = validator.validate(mutate(fixture.json(), root -> {
            root.put("@class", "java.lang.ProcessBuilder");
            data(root).put("@type", "com.evil.Gadget");
        }), null);
        assertEquals(fixture.event(), validatedEvent.payload(),
            "type hints are ignored: classes are never instantiated");
        assertEquals(validator.validate(fixture.json(), null).fingerprint(), validatedEvent.fingerprint(),
            "unknown fields are not part of the fingerprint");
    }

    // 19
    @Test
    void theLanguageIsOptionalAndPartOfTheFingerprintOnlyWhenPresent() {
        var without = validator.validate(fixture.json(), null);
        assertNull(((CompanyInvitationCreatedEvent) without.payload()).data().language());
        assertEquals(without.fingerprint(),
            validator.validate(mutate(fixture.json(), node -> data(node).putNull("language")), null).fingerprint());
        var english = validator.validate(mutate(fixture.json(), node -> data(node).put("language", "en-US")), null);
        assertEquals("en-US", ((CompanyInvitationCreatedEvent) english.payload()).data().language());
        assertNotEquals(without.fingerprint(), english.fingerprint());
        for (String bad : new String[] {"", "EN", "en_US", "../en"}) {
            assertThrows(InvalidEventException.class,
                () -> validator.validate(mutate(fixture.json(), node -> data(node).put("language", bad)), null), bad);
        }
    }

    @Test
    void fingerprintIsDeterministic() {
        assertEquals(validator.validate(fixture.json(), null).fingerprint(), validator.validate(fixture.json(), null).fingerprint());
        var other = new EventValidator(EventValidator.DEFAULT_MAX_MESSAGE_BYTES);
        assertEquals(validator.validate(fixture.json(), null).fingerprint(), other.validate(fixture.json(), null).fingerprint());
    }

    // 20
    @Test
    void fingerprintIgnoresJsonFormattingOrderAndEquivalentRepresentations() {
        String base = validator.validate(fixture.json(), null).fingerprint();
        var event = fixture.event();
        var encryptedInvitationToken = event.protectedToken();
        var data = event.data();
        // Different order, spaces, Unicode escapes, uppercase UUIDs and a date with another equivalent precision.
        String reordered = """
            {
              "protectedToken": {"ciphertext": "%s", "nonce": "%s", "keyId": "%s", "algorithm": "%s"},
              "data": {"expiresAt": "%s", "role": "\\u0043ASHIER", "recipientEmail": "%s", "invitedBy": "%s",
                       "companyName": "%s", "companyId": %d, "invitationId": "%s"},
              "aggregateId": "%s", "aggregateType": "COMPANY_INVITATION",
              "occurredAt": "2026-12-13T20:00:00.123456000Z", "eventVersion": 1,
              "eventType": "company.invitation.created", "eventId": "%s"
            }
            """.formatted(encryptedInvitationToken.ciphertext(), encryptedInvitationToken.nonce(), encryptedInvitationToken.keyId(), encryptedInvitationToken.algorithm(), data.expiresAt(), data.recipientEmail(),
            data.invitedBy(), data.companyName(), data.companyId(), data.invitationId(), event.aggregateId(),
            event.eventId().toString().toUpperCase());
        assertEquals(base, validator.validate(reordered, null).fingerprint());
    }

    // 21
    @Test
    void fingerprintChangesWhenRelevantDataChanges() {
        String base = validator.validate(fixture.json(), null).fingerprint();
        assertNotEquals(base, validator.validate(mutate(fixture.json(), node -> data(node).put("companyName", "Otra")),
            null).fingerprint());
        assertNotEquals(base, validator.validate(mutate(fixture.json(), node -> data(node).put("role", "VIEWER")), null)
            .fingerprint());
        assertNotEquals(base, validator.validate(mutate(fixture.json(),
            node -> data(node).put("expiresAt", OCCURRED.plus(Duration.ofHours(1)).toString())), null).fingerprint());
        assertNotEquals(base, validator.validate(mutate(fixture.json(), node -> token(node).put("keyId", "otra-clave")),
            null).fingerprint());
        var otherToken = valid(OCCURRED).event().protectedToken();
        assertNotEquals(base, validator.validate(mutate(fixture.json(), node -> {
            token(node).put("nonce", otherToken.nonce());
            token(node).put("ciphertext", otherToken.ciphertext());
        }), null).fingerprint(), "other encrypted material");
    }

    @Test
    void codesAndMessagesNeverContainValues() {
        var exception = rejected(root -> data(root).put("role", "OWNER"));
        assertFalse(exception.getMessage().contains("ana@example.com"));
        assertFalse(exception.getMessage().contains(fixture.event().protectedToken().ciphertext()));
        assertTrue(exception.code().length() <= 100);
    }
}
