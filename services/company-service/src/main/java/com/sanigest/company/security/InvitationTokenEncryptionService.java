package com.sanigest.company.security;

import com.sanigest.contract.company.event.EncryptedInvitationToken;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.contract.company.event.InvitationTokenCipher;
import com.sanigest.contract.company.event.InvitationTokenCryptoException;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.security.SecureRandom;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import com.sanigest.company.dtos.InvitationEncryptionKey;

/**
 * Cifra el token de invitación con la clave activa (AES-256-GCM, nonce aleatorio por operación y AAD
 * derivado de los metadatos del evento). Company Service solo cifra: el descifrado corresponde al
 * consumidor autorizado, con {@link InvitationTokenCipher#decrypt}.
 * <p>
 * No registra entradas ni salidas. Un fallo lanza {@link ServiceException} INTERNAL, lo que revierte la
 * transacción de la invitación; nunca se recurre a texto plano.
 */
@Component
public class InvitationTokenEncryptionService {

    private final InvitationEncryptionKeyProvider keys;
    private final SecureRandom random;

    @Autowired
    public InvitationTokenEncryptionService(InvitationEncryptionKeyProvider keys) {
        this(keys, new SecureRandom());
    }

    InvitationTokenEncryptionService(InvitationEncryptionKeyProvider keys, SecureRandom random) {
        this.keys = Objects.requireNonNull(keys, "keys");
        this.random = Objects.requireNonNull(random, "random");
    }

    public EncryptedInvitationToken encrypt(String rawToken, InvitationEncryptionContext context) {
        try {
            InvitationEncryptionKey key = keys.activeKey();
            return InvitationTokenCipher.encrypt(key.keyId(), key.key(), rawToken, context, random);
        } catch (InvitationTokenCryptoException | IllegalStateException e) {
            throw new ServiceException(ErrorCode.INTERNAL, "No se pudo proteger el token de invitación");
        }
    }
}
