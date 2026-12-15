package com.sanigest.notification.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * Fingerprint semántico de un evento: SHA-256 (hexadecimal en minúsculas) de una codificación canónica.
 * <p>
 * <b>Canonicalización v1</b> (misma técnica que el AAD de las invitaciones): una etiqueta que identifica el
 * contrato y su versión de canonicalización, seguida de los campos semánticos en un orden fijo. Cada elemento
 * se codifica como longitud (entero de 4 bytes big-endian) + bytes UTF-8, sin separadores ambiguos.
 * <p>
 * Los valores se toman <b>después</b> de interpretar el JSON y normalizar sus tipos (UUID en minúsculas,
 * instantes en ISO-8601 UTC, enteros en decimal), así que el orden de las propiedades, los espacios, los escapes
 * Unicode o la precisión con que se escriban las fechas no cambian el resultado. No incluye metadata de
 * transporte (offset, partición, fecha de recepción, worker).
 */
public final class EventFingerprint {

    private EventFingerprint() {}

    public static String of(String label, List<String> fields) {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(fields, "fields");
        MessageDigest digest = sha256();
        update(digest, label);
        for (String field : fields) {
            update(digest, Objects.requireNonNull(field, "field"));
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /** SHA-256 hexadecimal de los bytes UTF-8 de un texto (identifica el mensaje original sin guardarlo). */
    public static String sha256Hex(String text) {
        return HexFormat.of().formatHex(sha256().digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static void update(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
