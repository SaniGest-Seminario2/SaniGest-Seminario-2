package com.sanigest.company.security;

import java.util.Optional;
import com.sanigest.company.dtos.InvitationEncryptionKey;

/**
 * Origen de las claves de cifrado de tokens de invitación. La implementación actual las lee de la
 * configuración ({@link ConfiguredInvitationEncryptionKeyProvider}); puede sustituirse por AWS KMS,
 * Secrets Manager, Vault u otro gestor sin cambiar a los consumidores.
 */
public interface InvitationEncryptionKeyProvider {

    /** Clave con la que se cifran los tokens nuevos. */
    InvitationEncryptionKey activeKey();

    /** Clave por identificador, incluidas claves anteriores conservadas durante una rotación. */
    Optional<InvitationEncryptionKey> findKey(String keyId);
}
