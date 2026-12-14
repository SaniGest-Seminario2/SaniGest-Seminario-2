package com.sanigest.contract.company.event;

import java.util.Objects;

/**
 * Token de invitación cifrado con AES-256-GCM (ver {@link InvitationTokenCipher}).
 *
 * @param algorithm  siempre {@value InvitationTokenCipher#ALGORITHM}
 * @param keyId      identificador de la clave usada; permite rotar claves
 * @param nonce      Base64 estándar (RFC 4648 §4, con relleno) de los 12 bytes del nonce
 * @param ciphertext Base64 estándar del texto cifrado seguido del tag de autenticación de 16 bytes
 */
public record EncryptedInvitationToken(String algorithm, String keyId, String nonce, String ciphertext) {

    public EncryptedInvitationToken {
        Objects.requireNonNull(algorithm, "algorithm");
        Objects.requireNonNull(keyId, "keyId");
        Objects.requireNonNull(nonce, "nonce");
        Objects.requireNonNull(ciphertext, "ciphertext");
    }

    /** No muestra el nonce ni el texto cifrado. */
    @Override
    public String toString() {
        return "EncryptedInvitationToken[algorithm=" + algorithm + ", keyId=" + keyId + ", nonce=<redacted>, ciphertext=<redacted>]";
    }
}
