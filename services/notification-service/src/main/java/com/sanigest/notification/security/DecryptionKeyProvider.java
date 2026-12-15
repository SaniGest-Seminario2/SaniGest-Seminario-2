package com.sanigest.notification.security;

import javax.crypto.SecretKey;

/**
 * Resuelve la clave con la que Company Service cifró un token, por su {@code keyId}. Solo descifrado: Notification
 * Service no tiene clave activa de cifrado ni genera tokens.
 * <p>
 * Contrato de toda implementación:
 * <ul>
 *   <li>Solo devuelve claves autorizadas explícitamente para ese {@code keyId}. Nunca otra clave como alternativa,
 *       nunca una clave generada al vuelo y nunca prueba varias claves.</li>
 *   <li>El {@code keyId} es un identificador opaco validado; jamás se interpreta como ruta, URL ni nombre de
 *       recurso.</li>
 *   <li>No ejecuta llamadas remotas dentro de una transacción de base de datos: un futuro proveedor KMS/Vault se
 *       invoca después de cerrar la transacción de lectura (ver {@link NotificationSecretResolver}).</li>
 * </ul>
 * Implementación actual: {@link ConfiguredDecryptionKeyProvider}. Futuras: AWS KMS (envelope encryption), Secrets
 * Manager o Vault, sin cambiar a los consumidores.
 */
public interface DecryptionKeyProvider {

    /**
     * @throws InvitationDecryptionException INVALID_KEY_ID, DECRYPTION_KEY_NOT_FOUND o KEY_PROVIDER_UNAVAILABLE
     */
    SecretKey resolveDecryptionKey(String keyId);
}
