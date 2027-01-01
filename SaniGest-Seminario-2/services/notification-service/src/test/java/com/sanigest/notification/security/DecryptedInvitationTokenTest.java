package com.sanigest.notification.security;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.notification.enums.failure.DecryptionFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;
import com.sanigest.notification.support.InvitationEventFixtures;

import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

/**
 * §33. Limitation: these tests only check what the object controls (its array, its view, its API). They cannot prove
 * that the JVM keeps no copies (buffers of the cryptographic provider, objects moved by the GC, Strings created by
 * the caller, heap dumps).
 */
class DecryptedInvitationTokenTest {

    private final String token = InvitationEventFixtures.newToken();

    private DecryptedInvitationToken newToken(byte[] owned) {
        return new DecryptedInvitationToken(owned);
    }

    @Test
    void toStringNeverRevealsTheToken() {
        try (var decryptedInvitationToken = newToken(token.getBytes(StandardCharsets.US_ASCII))) {
            assertEquals("DecryptedInvitationToken[REDACTED]", decryptedInvitationToken.toString());
            assertEquals("DecryptedInvitationToken[REDACTED]", String.valueOf(decryptedInvitationToken));
            decryptedInvitationToken.withToken(chars -> {
                assertEquals("[REDACTED]", chars.toString(), "the view is not converted to a String either");
                assertEquals("x[REDACTED]", "x" + chars);
                return null;
            });
        }
    }

    @Test
    void controlledAccessGivesTheExactTokenOnlyInsideTheCallback() {
        var leaked = new AtomicReference<CharSequence>();
        try (var decryptedInvitationToken = newToken(token.getBytes(StandardCharsets.US_ASCII))) {
            String copy = decryptedInvitationToken.withToken(chars -> {
                leaked.set(chars);
                assertEquals(43, chars.length());
                assertEquals(token.charAt(0), chars.charAt(0));
                assertThrows(IndexOutOfBoundsException.class, () -> chars.charAt(43));
                assertThrows(UnsupportedOperationException.class, () -> chars.subSequence(0, 5));
                return new StringBuilder().append(chars).toString();
            });
            assertEquals(token, copy);
            // The view that escaped the callback no longer works.
            assertThrows(IllegalStateException.class, () -> leaked.get().charAt(0));
            assertThrows(IllegalStateException.class, () -> leaked.get().length());
        }
    }

    @Test
    void closeOverwritesTheManagedBufferAndBlocksFurtherAccess() {
        byte[] owned = token.getBytes(StandardCharsets.US_ASCII);
        var decryptedInvitationToken = newToken(owned);
        assertFalse(decryptedInvitationToken.closed());
        decryptedInvitationToken.close();
        assertTrue(decryptedInvitationToken.closed());
        for (byte character : owned) {
            assertEquals(0, character, "the managed array is zeroed");
        }
        assertThrows(IllegalStateException.class, () -> decryptedInvitationToken.withToken(characters -> characters));
        assertThrows(IllegalStateException.class, decryptedInvitationToken::length);
        decryptedInvitationToken.close(); // idempotent
    }

    @Test
    void closingInsideTheCallbackInvalidatesTheView() {
        var decryptedInvitationToken = newToken(token.getBytes(StandardCharsets.US_ASCII));
        assertThrows(IllegalStateException.class, () -> decryptedInvitationToken.withToken(chars -> {
            decryptedInvitationToken.close();
            return chars.charAt(0);
        }));
    }

    @Test
    void noMutableStateOrSecretIsExposedThroughTheApi() {
        assertFalse(Serializable.class.isAssignableFrom(DecryptedInvitationToken.class));
        assertTrue(Modifier.isFinal(DecryptedInvitationToken.class.getModifiers()));
        for (Field field : DecryptedInvitationToken.class.getDeclaredFields()) {
            assertTrue(Modifier.isPrivate(field.getModifiers()), field.getName());
        }
        for (Method method : DecryptedInvitationToken.class.getDeclaredMethods()) {
            assertNotEquals(byte[].class, method.getReturnType(), method.getName());
            assertNotEquals(char[].class, method.getReturnType(), method.getName());
            if (method.getReturnType() == String.class) {
                assertEquals("toString", method.getName(), "the only String is the redacted one");
            }
            assertFalse(method.getName().startsWith("get"), "no JavaBean getters: " + method.getName());
        }
        // Non-public constructor: only the decryption service creates instances.
        for (var constructor : DecryptedInvitationToken.class.getDeclaredConstructors()) {
            assertFalse(Modifier.isPublic(constructor.getModifiers()));
        }
    }

    @Test
    void jsonSerializationDoesNotExposeTheToken() {
        try (var decryptedInvitationToken = newToken(token.getBytes(StandardCharsets.US_ASCII))) {
            String json;
            try {
                json = JsonMapper.builder().build().writeValueAsString(decryptedInvitationToken);
            } catch (RuntimeException exception) {
                json = String.valueOf(exception.getMessage());
            }
            assertFalse(json.contains(token), json);
        }
    }

    @Test
    void errorsDoNotPrintTheToken() {
        var exception = new InvitationDecryptionException(DecryptionFailure.INVALID_DECRYPTED_TOKEN);
        assertFalse(exception.getMessage().contains(token));
        assertEquals(0, exception.getStackTrace().length);
    }
}
