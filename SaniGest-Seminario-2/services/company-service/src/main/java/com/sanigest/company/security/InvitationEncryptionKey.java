package com.sanigest.company.security;

import java.util.Objects;

import javax.crypto.SecretKey;

/** AES key identified by {@code keyId}. {@link #toString()} never shows the material. */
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
