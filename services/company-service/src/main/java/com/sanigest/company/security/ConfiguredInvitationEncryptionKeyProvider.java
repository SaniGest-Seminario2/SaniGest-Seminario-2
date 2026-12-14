package com.sanigest.company.security;

import com.sanigest.company.config.InvitationEncryptionProperties;
import com.sanigest.contract.company.event.InvitationTokenCipher;

import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;

import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;
import com.sanigest.company.dtos.InvitationEncryptionKey;

/**
 * Clave única tomada de {@code company.invitation.encryption.*} (variables de entorno o secretos montados).
 * Se valida al arrancar: sin una clave Base64 de exactamente 32 bytes y un {@code keyId} válido, el
 * servicio no arranca. Nunca se genera una clave automáticamente (los eventos ya guardados quedarían
 * indescifrables) ni se recurre a texto plano.
 * <p>
 * Apta para desarrollo local. En producción debe sustituirse por un gestor de secretos con control de acceso,
 * auditoría y rotación (ver docs/company-outbox.md).
 */
@Component
public class ConfiguredInvitationEncryptionKeyProvider implements InvitationEncryptionKeyProvider {

    private static final Pattern KEY_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    private final InvitationEncryptionKey activeKey;

    public ConfiguredInvitationEncryptionKeyProvider(InvitationEncryptionProperties properties) {
        String keyId = properties.keyId();
        if (keyId == null || !KEY_ID.matcher(keyId).matches()) {
            throw new IllegalStateException(
                "INVITATION_ENCRYPTION_KEY_ID debe tener entre 1 y 64 caracteres [A-Za-z0-9._-]");
        }
        String encoded = properties.key();
        if (encoded == null || encoded.isBlank()) {
            throw new IllegalStateException("INVITATION_ENCRYPTION_KEY no está configurada");
        }
        byte[] material;
        try {
            material = Base64.getDecoder().decode(encoded.strip());
        } catch (IllegalArgumentException e) {
            // Sin el valor ni la causa: podrían contener parte de la clave.
            throw new IllegalStateException("INVITATION_ENCRYPTION_KEY no es Base64 válido");
        }
        try {
            if (material.length != InvitationTokenCipher.KEY_BYTES) {
                throw new IllegalStateException("INVITATION_ENCRYPTION_KEY debe decodificar exactamente 32 bytes");
            }
            this.activeKey = new InvitationEncryptionKey(keyId, new SecretKeySpec(material, "AES"));
        } finally {
            Arrays.fill(material, (byte) 0);
        }
    }

    @Override
    public InvitationEncryptionKey activeKey() {
        return activeKey;
    }

    @Override
    public Optional<InvitationEncryptionKey> findKey(String keyId) {
        return activeKey.keyId().equals(keyId) ? Optional.of(activeKey) : Optional.empty();
    }
}
