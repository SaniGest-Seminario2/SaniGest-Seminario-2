package com.sanigest.cache.utils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Builds keys without exposing external identifiers in Redis (MONITOR, KEYS, dumps). */
public final class CacheKeys {

    private CacheKeys() {
    }

    /**
     * Hexadecimal SHA-256 of the parts separated by {@code \u0000}, so that ("ab","c") and ("a","bc") do not
     * collide.
     */
    public static String hash(String... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) digest.update((byte) 0);
                digest.update(parts[i].getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 no disponible", exception);
        }
    }
}
