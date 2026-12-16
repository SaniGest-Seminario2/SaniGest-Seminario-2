package com.sanigest.cache;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Construcción de claves sin exponer identificadores externos en Redis (MONITOR, KEYS, volcados). */
public final class CacheKeys {

    private CacheKeys() {
    }

    /**
     * SHA-256 en hexadecimal de las partes separadas por {@code \u0000}, para que ("ab","c") y ("a","bc") no
     * colisionen.
     */
    public static String hash(String... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) digest.update((byte) 0);
                digest.update(parts[i].getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
