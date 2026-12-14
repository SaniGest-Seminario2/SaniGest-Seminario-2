package com.sanigest.company.dtos;

import java.util.Objects;

import javax.crypto.SecretKey;

/** Clave AES identificada por {@code keyId}. {@link #toString()} nunca muestra el material. */
public record InvitationEncryptionKey(String keyId, SecretKey key) {

    public InvitationEncryptionKey {
        Objects.requireNonNull(keyId, "keyId");
        Objects.requireNonNull(key, "key");
    }

    @Override
    public String toString() {
        return "InvitationEncryptionKey[keyId=" + keyId + ", key=<redacted>]";
    }
}
