package com.sanigest.company.security;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Generates invitation tokens and calculates their hash.
 * <ul>
 *   <li>Token: 32 bytes from {@link SecureRandom} (256 bits of entropy) in URL-safe Base64 without
 *   padding:
 *       43 characters {@code [A-Za-z0-9_-]}, suitable for a link. It does not derive from dates, emails or
 *       identifiers.</li>
 *   <li>Hash: SHA-256 in lowercase hexadecimal (64 characters). With 256 bits of entropy there is no need
 *   for
 *       a password hashing algorithm: brute force over the hash is infeasible.</li>
 * </ul>
 * No error message includes the token or the hash.
 */
@Component
public class InvitationTokenGenerator {

    public static final int TOKEN_BYTES = 32;
    /** Length of the encoded token: ceil(32 * 8 / 6) = 43 characters. */
    public static final int TOKEN_LENGTH = 43;
    public static final int HASH_LENGTH = 64;

    private static final Pattern TOKEN_FORMAT = Pattern.compile("[A-Za-z0-9_-]{" + TOKEN_LENGTH + "}");
    private static final Pattern HASH_FORMAT = Pattern.compile("[0-9a-f]{" + HASH_LENGTH + "}");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final HexFormat HEX = HexFormat.of();

    private final SecureRandom secureRandom;

    public InvitationTokenGenerator() {
        this(new SecureRandom());
    }

    InvitationTokenGenerator(SecureRandom secureRandom) {
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom");
    }

    public GeneratedInvitationToken generate() {
        byte[] randomBytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(randomBytes);
        String rawToken = ENCODER.encodeToString(randomBytes);
        return new GeneratedInvitationToken(rawToken, hash(rawToken));
    }

    /**
     * Hexadecimal SHA-256 of the token.
     *
     * @throws ServiceException INVALID_ARGUMENT if the token is null, empty or does not have the
     * generated format
     */
    public String hash(String rawToken) {
        if (!isWellFormedToken(rawToken)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "invalidInvitationToken");
        }
        return HEX.formatHex(sha256(rawToken));
    }

    /**
     * Compares {@code rawToken}'s hash with {@code expectedHash} in constant time.
     * A malformed token never matches.
     *
     * @throws IllegalArgumentException if {@code expectedHash} is not a valid hash (corrupt internal value)
     */
    public boolean matches(String rawToken, String expectedHash) {
        if (!isValidHash(expectedHash)) {
            throw new IllegalArgumentException("The expected hash does not have the hexadecimal SHA-256 format");
        }
        if (!isWellFormedToken(rawToken)) {
            return false;
        }
        return MessageDigest.isEqual(sha256(rawToken), HEX.parseHex(expectedHash));
    }

    /** {@code true} if the value is a 64-character lowercase hexadecimal SHA-256. */
    public static boolean isValidHash(String value) {
        return value != null && HASH_FORMAT.matcher(value).matches();
    }

    /**
     * {@code true} if the value has exactly the generated format (43 URL-safe Base64 characters without padding).
     * It does not transform the value: it neither trims spaces nor changes case.
     */
    public static boolean isWellFormedToken(String rawToken) {
        return rawToken != null && TOKEN_FORMAT.matcher(rawToken).matches();
    }

    private static byte[] sha256(String rawToken) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException exception) {
            // Every JRE must provide SHA-256.
            throw new IllegalStateException("SHA-256 no disponible", exception);
        }
    }
}
