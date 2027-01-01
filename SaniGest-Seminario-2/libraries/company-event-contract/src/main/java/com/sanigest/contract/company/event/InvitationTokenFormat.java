package com.sanigest.contract.company.event;

import java.util.Arrays;
import java.util.Base64;

/**
 * Format of the cleartext invitation token, exactly as Company Service generates it
 * ({@code InvitationTokenGenerator}): {@value #TOKEN_BYTES} random bytes in unpadded URL-safe Base64, that is,
 * exactly {@value #TOKEN_LENGTH} characters {@code [A-Za-z0-9_-]} in canonical form (the last character's 2
 * leftover bits are zero).
 * <p>
 * The consumer uses it to check that the decrypted token has the expected shape. It normalizes nothing: a token
 * that does not match the format is rejected, never corrected. Checking the format does not prove that the token
 * belongs to a valid invitation; only Company Service can do that against its hash when accepting.
 * <p>
 * It works on the token's ASCII bytes so as not to create a {@link String} with the secret.
 */
public final class InvitationTokenFormat {

    public static final int TOKEN_BYTES = 32;
    /** ceil(32 * 8 / 6) = 43 characters. */
    public static final int TOKEN_LENGTH = 43;

    private InvitationTokenFormat() {}

    /** {@code true} if {@code token} (the token's ASCII/UTF-8 bytes) has exactly the generated format. */
    public static boolean isWellFormed(byte[] token) {
        if (token == null || token.length != TOKEN_LENGTH) {
            return false;
        }
        for (byte character : token) {
            if (!isAllowed(character)) {
                return false;
            }
        }
        byte[] decoded = null;
        byte[] reencoded = null;
        try {
            decoded = Base64.getUrlDecoder().decode(token);
            if (decoded.length != TOKEN_BYTES) {
                return false;
            }
            // Canonical form: the JDK decoder ignores the last character's leftover bits.
            reencoded = Base64.getUrlEncoder().withoutPadding().encode(decoded);
            return Arrays.equals(reencoded, token);
        } catch (IllegalArgumentException exception) {
            return false;
        } finally {
            if (decoded != null) Arrays.fill(decoded, (byte) 0);
            if (reencoded != null) Arrays.fill(reencoded, (byte) 0);
        }
    }

    /** Convenience for tests and for the producer; it creates copies, do not use with secrets whose lifetime is controlled. */
    public static boolean isWellFormed(String token) {
        // A non-ASCII character becomes '?', which is not allowed.
        return token != null && isWellFormed(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    private static boolean isAllowed(byte character) {
        return (character >= 'A' && character <= 'Z') || (character >= 'a' && character <= 'z')
            || (character >= '0' && character <= '9') || character == '-' || character == '_';
    }
}
