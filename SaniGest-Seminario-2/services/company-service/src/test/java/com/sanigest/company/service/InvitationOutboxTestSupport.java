package com.sanigest.company.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sanigest.company.security.InvitationEncryptionKeyProvider;
import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.contract.company.event.InvitationTokenCipher;

/**
 * Test utilities that reproduce what the authorized consumer will do: read the payload with the same
 * mapper kafka-messaging uses (Jackson 2 + JavaTimeModule), rebuild the AAD from the event and decrypt
 * with the key given by {@code keyId}.
 */
public final class InvitationOutboxTestSupport {

    /** TEST ONLY key (bytes 0..31), never use it outside the tests. */
    public static final String TEST_KEY_PROPERTY = "company.invitation.encryption.key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";
    public static final String TEST_KEY_ID_PROPERTY = "company.invitation.encryption.key-id=test-key-v1";

    private static final ObjectMapper CONSUMER_MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

    private InvitationOutboxTestSupport() {}

    public static CompanyInvitationCreatedEvent readAsConsumer(String payload) {
        try {
            return CONSUMER_MAPPER.readValue(payload, CompanyInvitationCreatedEvent.class);
        } catch (Exception exception) {
            throw new AssertionError("The payload is not readable by the consumer", exception);
        }
    }

    public static String decryptAsConsumer(InvitationEncryptionKeyProvider keys, CompanyInvitationCreatedEvent event) {
        var key = keys.findKey(event.protectedToken().keyId()).orElseThrow().key();
        return InvitationTokenCipher.decrypt(key, event.protectedToken(), InvitationEncryptionContext.of(event));
    }
}
