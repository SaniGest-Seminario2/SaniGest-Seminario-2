package com.sanigest.contract.company.event;

import com.sanigest.contract.company.event.InvitationTokenCryptoException.Reason;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Authenticated encryption of the invitation token, shared by the producer (Company Service) and the consumer
 * (Notification Service) so that both use exactly the same format.
 * <ul>
 *   <li>AES-256-GCM (the JDK's {@code AES/GCM/NoPadding}), 32-byte key.</li>
 *   <li>Random 12-byte nonce ({@link SecureRandom}), new on every encryption.</li>
 *   <li>128-bit tag, appended by the JDK to the ciphertext.</li>
 *   <li>AAD: {@link InvitationEncryptionContext#toAad()}.</li>
 *   <li>Plaintext: the token in UTF-8. Nonce and ciphertext in padded standard Base64 (RFC 4648 §4).</li>
 * </ul>
 * Each operation creates its own {@link Cipher} instance: the class is stateless and thread-safe.
 * Any failure is reported with {@link InvitationTokenCryptoException}, a {@link Reason} and a generic message.
 * <p>
 * When decrypting, nonce and ciphertext must be in <b>canonical</b> Base64 (what {@link Base64#getEncoder()}
 * produces): it is exactly what {@link #encrypt} emits, so the requirement does not affect legitimate events
 * already published and removes alternative representations of the same material.
 */
public final class InvitationTokenCipher {

    public static final String ALGORITHM = "AES-256-GCM";
    public static final int KEY_BYTES = 32;
    public static final int NONCE_BYTES = 12;
    public static final int TAG_BITS = 128;
    public static final int TAG_BYTES = TAG_BITS / 8;
    /** Upper bound of the cleartext token accepted when decrypting (same as the consumer's validation). */
    public static final int MAX_PLAINTEXT_BYTES = 1024;

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    private InvitationTokenCipher() {}

    public static EncryptedInvitationToken encrypt(String keyId, SecretKey key, String rawToken,
                                                   InvitationEncryptionContext context, SecureRandom random) {
        Objects.requireNonNull(random, "random");
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        return encrypt(keyId, key, rawToken, context, nonce);
    }

    /** With an explicit nonce: only for test vectors. Reusing a nonce with the same key breaks GCM. */
    static EncryptedInvitationToken encrypt(String keyId, SecretKey key, String rawToken,
                                            InvitationEncryptionContext context, byte[] nonce) {
        requireKey(key);
        if (keyId == null || keyId.isBlank()) {
            throw new InvitationTokenCryptoException(Reason.INVALID_KEY_ID, "Invalid key identifier");
        }
        if (rawToken == null || rawToken.isEmpty()) {
            throw new InvitationTokenCryptoException(Reason.INVALID_PLAINTEXT, "There is no token to encrypt");
        }
        Objects.requireNonNull(context, "context");
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(context.toAad());
            byte[] ciphertext = cipher.doFinal(rawToken.getBytes(StandardCharsets.UTF_8));
            Base64.Encoder base64 = Base64.getEncoder();
            return new EncryptedInvitationToken(ALGORITHM, keyId, base64.encodeToString(nonce), base64.encodeToString(ciphertext));
        } catch (GeneralSecurityException exception) {
            throw new InvitationTokenCryptoException(Reason.CRYPTO_PROVIDER_FAILURE,
                "Could not encrypt the invitation token", exception);
        }
    }

    /**
     * Decrypts and verifies the token. Fails if the key, the nonce, the ciphertext or any context metadata does
     * not match those used to encrypt. Returns an immutable {@link String}: consumers that need to control the
     * secret's lifetime in memory must use {@link #decryptToBytes}.
     */
    public static String decrypt(SecretKey key, EncryptedInvitationToken token, InvitationEncryptionContext context) {
        byte[] plaintext = decryptToBytes(key, token, context);
        try {
            return new String(plaintext, StandardCharsets.UTF_8);
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    /**
     * Same as {@link #decrypt}, but returns the token's UTF-8 bytes in a new array whose ownership passes to the
     * caller, who must overwrite it when it is no longer needed.
     * <p>
     * GCM's {@code doFinal} verifies the tag before returning anything: on an authentication failure no partial
     * plaintext is obtained.
     *
     * @throws InvitationTokenCryptoException with the corresponding {@link Reason}
     */
    public static byte[] decryptToBytes(SecretKey key, EncryptedInvitationToken token, InvitationEncryptionContext context) {
        requireKey(key);
        Objects.requireNonNull(context, "context");
        Decoded decoded = decode(token);
        byte[] authenticatedData = context.toAad();
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, decoded.nonce()));
            cipher.updateAAD(authenticatedData);
            return cipher.doFinal(decoded.ciphertext());
        } catch (AEADBadTagException exception) {
            // Tampered data, or a different key or AAD. No cause: it adds nothing and must not be logged.
            throw new InvitationTokenCryptoException(Reason.AUTHENTICATION_FAILED, "Could not verify the invitation token");
        } catch (GeneralSecurityException exception) {
            throw new InvitationTokenCryptoException(Reason.CRYPTO_PROVIDER_FAILURE, "Could not decrypt the invitation token");
        } finally {
            Arrays.fill(authenticatedData, (byte) 0);
        }
    }

    /**
     * Checks the structure of the encrypted material without a key or decryption: supported algorithm, 12-byte
     * nonce and ciphertext of valid length, both in canonical Base64. Allows rejecting malformed material before
     * resolving a key. It does <b>not</b> prove authenticity: only the GCM tag does that in
     * {@link #decryptToBytes}.
     *
     * @throws InvitationTokenCryptoException UNSUPPORTED_ALGORITHM, INVALID_NONCE or INVALID_CIPHERTEXT
     */
    public static void requireWellFormed(EncryptedInvitationToken token) {
        decode(token);
    }

    private record Decoded(byte[] nonce, byte[] ciphertext) {}

    private static Decoded decode(EncryptedInvitationToken token) {
        Objects.requireNonNull(token, "token");
        if (!ALGORITHM.equals(token.algorithm())) {
            throw new InvitationTokenCryptoException(Reason.UNSUPPORTED_ALGORITHM, "Unsupported encryption algorithm");
        }
        byte[] nonce = canonicalBase64(token.nonce());
        if (nonce == null || nonce.length != NONCE_BYTES) {
            throw new InvitationTokenCryptoException(Reason.INVALID_NONCE, "Encrypted token with an invalid format");
        }
        byte[] ciphertext = canonicalBase64(token.ciphertext());
        if (ciphertext == null || ciphertext.length <= TAG_BYTES || ciphertext.length > TAG_BYTES + MAX_PLAINTEXT_BYTES) {
            throw new InvitationTokenCryptoException(Reason.INVALID_CIPHERTEXT, "Encrypted token with an invalid format");
        }
        return new Decoded(nonce, ciphertext);
    }

    /** Padded standard Base64 in canonical form, or {@code null} if it is not. */
    private static byte[] canonicalBase64(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(text);
            return Base64.getEncoder().encodeToString(bytes).equals(text) ? bytes : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static void requireKey(SecretKey key) {
        if (key == null || !"AES".equalsIgnoreCase(key.getAlgorithm())) {
            throw new InvitationTokenCryptoException(Reason.INVALID_KEY, "Invalid encryption key");
        }
        byte[] encoded = key.getEncoded();
        boolean valid = encoded != null && encoded.length == KEY_BYTES;
        if (encoded != null) {
            Arrays.fill(encoded, (byte) 0);
        }
        if (!valid) {
            throw new InvitationTokenCryptoException(Reason.INVALID_KEY, "The encryption key must be 256 bits");
        }
    }
}
