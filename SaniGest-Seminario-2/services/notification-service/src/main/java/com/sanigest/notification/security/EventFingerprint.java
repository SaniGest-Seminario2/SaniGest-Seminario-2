package com.sanigest.notification.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * Semantic fingerprint of an event: SHA-256 (lowercase hexadecimal) of a canonical encoding.
 * <p>
 * <b>Canonicalization v1</b> (same technique as the invitations' AAD): a label that identifies the contract and
 * its canonicalization version, followed by the semantic fields in a fixed order. Each element is encoded as
 * length (4-byte big-endian integer) + UTF-8 bytes, without ambiguous separators.
 * <p>
 * The values are taken <b>after</b> parsing the JSON and normalizing their types (UUIDs in lowercase, instants
 * in ISO-8601 UTC, integers in decimal), so the order of the properties, the spaces, the Unicode escapes or the
 * precision the dates are written with do not change the result. It does not include transport metadata (offset,
 * partition, reception date, worker).
 */
public final class EventFingerprint {

    private EventFingerprint() {}

    public static String of(String label, List<String> fields) {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(fields, "fields");
        MessageDigest digest = sha256Digest();
        update(digest, label);
        for (String field : fields) {
            update(digest, Objects.requireNonNull(field, "field"));
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /** Hexadecimal SHA-256 of a text's UTF-8 bytes (it identifies the original message without storing it). */
    public static String sha256Hex(String text) {
        return HexFormat.of().formatHex(sha256Digest().digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static void update(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 no disponible", exception);
        }
    }
}
