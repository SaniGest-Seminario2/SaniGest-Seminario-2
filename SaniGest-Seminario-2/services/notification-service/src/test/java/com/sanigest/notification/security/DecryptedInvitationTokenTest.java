package com.sanigest.notification.security;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.notification.support.InvitationEventFixtures;

import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;
import com.sanigest.notification.enums.DecryptionFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;

/**
 * §33. Limitación: estas pruebas solo comprueban lo que controla el objeto (su arreglo, su vista, su API). No pueden
 * demostrar que la JVM no conserve copias (buffers del proveedor criptográfico, objetos movidos por el GC, Strings
 * creados por el llamador, volcados de heap).
 */
class DecryptedInvitationTokenTest {

    private final String token = InvitationEventFixtures.newToken();

    private DecryptedInvitationToken newToken(byte[] owned) {
        return new DecryptedInvitationToken(owned);
    }

    @Test
    void toStringNeverRevealsTheToken() {
        try (var t = newToken(token.getBytes(StandardCharsets.US_ASCII))) {
            assertEquals("DecryptedInvitationToken[REDACTED]", t.toString());
            assertEquals("DecryptedInvitationToken[REDACTED]", String.valueOf(t));
            t.withToken(chars -> {
                assertEquals("[REDACTED]", chars.toString(), "la vista tampoco se convierte en String");
                assertEquals("x[REDACTED]", "x" + chars);
                return null;
            });
        }
    }

    @Test
    void controlledAccessGivesTheExactTokenOnlyInsideTheCallback() {
        var leaked = new AtomicReference<CharSequence>();
        try (var t = newToken(token.getBytes(StandardCharsets.US_ASCII))) {
            String copy = t.withToken(chars -> {
                leaked.set(chars);
                assertEquals(43, chars.length());
                assertEquals(token.charAt(0), chars.charAt(0));
                assertThrows(IndexOutOfBoundsException.class, () -> chars.charAt(43));
                assertThrows(UnsupportedOperationException.class, () -> chars.subSequence(0, 5));
                return new StringBuilder().append(chars).toString();
            });
            assertEquals(token, copy);
            // La vista que escapó del callback ya no sirve.
            assertThrows(IllegalStateException.class, () -> leaked.get().charAt(0));
            assertThrows(IllegalStateException.class, () -> leaked.get().length());
        }
    }

    @Test
    void closeOverwritesTheManagedBufferAndBlocksFurtherAccess() {
        byte[] owned = token.getBytes(StandardCharsets.US_ASCII);
        var t = newToken(owned);
        assertFalse(t.closed());
        t.close();
        assertTrue(t.closed());
        for (byte b : owned) {
            assertEquals(0, b, "el arreglo administrado queda en ceros");
        }
        assertThrows(IllegalStateException.class, () -> t.withToken(c -> c));
        assertThrows(IllegalStateException.class, t::length);
        t.close(); // idempotente
    }

    @Test
    void closingInsideTheCallbackInvalidatesTheView() {
        var t = newToken(token.getBytes(StandardCharsets.US_ASCII));
        assertThrows(IllegalStateException.class, () -> t.withToken(chars -> {
            t.close();
            return chars.charAt(0);
        }));
    }

    @Test
    void noMutableStateOrSecretIsExposedThroughTheApi() {
        assertFalse(Serializable.class.isAssignableFrom(DecryptedInvitationToken.class));
        assertTrue(Modifier.isFinal(DecryptedInvitationToken.class.getModifiers()));
        for (Field f : DecryptedInvitationToken.class.getDeclaredFields()) {
            assertTrue(Modifier.isPrivate(f.getModifiers()), f.getName());
        }
        for (Method m : DecryptedInvitationToken.class.getDeclaredMethods()) {
            assertNotEquals(byte[].class, m.getReturnType(), m.getName());
            assertNotEquals(char[].class, m.getReturnType(), m.getName());
            if (m.getReturnType() == String.class) {
                assertEquals("toString", m.getName(), "el único String es el redactado");
            }
            assertFalse(m.getName().startsWith("get"), "sin getters de JavaBean: " + m.getName());
        }
        // Constructor no público: solo el servicio de descifrado crea instancias.
        for (var c : DecryptedInvitationToken.class.getDeclaredConstructors()) {
            assertFalse(Modifier.isPublic(c.getModifiers()));
        }
    }

    @Test
    void jsonSerializationDoesNotExposeTheToken() {
        try (var t = newToken(token.getBytes(StandardCharsets.US_ASCII))) {
            String json;
            try {
                json = JsonMapper.builder().build().writeValueAsString(t);
            } catch (RuntimeException e) {
                json = String.valueOf(e.getMessage());
            }
            assertFalse(json.contains(token), json);
        }
    }

    @Test
    void errorsDoNotPrintTheToken() {
        var e = new InvitationDecryptionException(DecryptionFailure.INVALID_DECRYPTED_TOKEN);
        assertFalse(e.getMessage().contains(token));
        assertEquals(0, e.getStackTrace().length);
    }
}
