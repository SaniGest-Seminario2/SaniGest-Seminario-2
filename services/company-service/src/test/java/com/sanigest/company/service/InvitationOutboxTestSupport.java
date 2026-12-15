package com.sanigest.company.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.contract.company.event.InvitationTokenCipher;
import com.sanigest.company.security.InvitationEncryptionKeyProvider;

/**
 * Utilidades de prueba que reproducen lo que hará el consumidor autorizado: leer el payload con el mismo
 * mapper que usa kafka-messaging (Jackson 2 + JavaTimeModule), reconstruir el AAD a partir del evento y
 * descifrar con la clave indicada por {@code keyId}.
 */
public final class InvitationOutboxTestSupport {

    /** Clave SOLO DE PRUEBA (bytes 0..31), nunca usar fuera de los tests. */
    public static final String TEST_KEY_PROPERTY = "company.invitation.encryption.key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";
    public static final String TEST_KEY_ID_PROPERTY = "company.invitation.encryption.key-id=test-key-v1";

    private static final ObjectMapper CONSUMER_MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

    private InvitationOutboxTestSupport() {}

    public static CompanyInvitationCreatedEvent readAsConsumer(String payload) {
        try {
            return CONSUMER_MAPPER.readValue(payload, CompanyInvitationCreatedEvent.class);
        } catch (Exception e) {
            throw new AssertionError("El payload no es legible por el consumidor", e);
        }
    }

    public static String decryptAsConsumer(InvitationEncryptionKeyProvider keys, CompanyInvitationCreatedEvent event) {
        var key = keys.findKey(event.protectedToken().keyId()).orElseThrow().key();
        return InvitationTokenCipher.decrypt(key, event.protectedToken(), InvitationEncryptionContext.of(event));
    }
}
