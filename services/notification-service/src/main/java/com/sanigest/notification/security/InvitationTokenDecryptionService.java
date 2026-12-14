package com.sanigest.notification.security;

import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.contract.company.event.EncryptedInvitationToken;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.contract.company.event.InvitationTokenCipher;
import com.sanigest.contract.company.event.InvitationTokenCryptoException;
import com.sanigest.contract.company.event.InvitationTokenFormat;

import java.time.Duration;
import java.util.Arrays;
import java.util.Objects;

import javax.crypto.SecretKey;

import org.springframework.stereotype.Component;
import com.sanigest.notification.enums.DecryptionFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;
import com.sanigest.notification.metrics.InvitationDecryptionMetrics;

/**
 * Recupera el token original de una invitación a partir del material que cifró Company Service.
 * <p>
 * Usa exactamente el contrato compartido ({@link InvitationTokenCipher}: AES-256-GCM, nonce de 12 bytes, tag de 128
 * bits al final del texto cifrado, Base64 estándar canónico, AAD canónico v1 de {@link InvitationEncryptionContext})
 * y la validación de formato del token del productor ({@link InvitationTokenFormat}).
 * <ol>
 *   <li>Estructura del material: algoritmo admitido (lista fija, no lo elige el evento), nonce y texto cifrado. Se
 *       comprueba antes de resolver la clave para que un material roto no se clasifique como fallo de clave.</li>
 *   <li>Contexto: debe ser {@code company.invitation.created} v1.</li>
 *   <li>Clave por {@code keyId} ({@link DecryptionKeyProvider}); sin alternativas.</li>
 *   <li>AES-GCM con el AAD reconstruido. {@code doFinal} verifica el tag antes de devolver datos: ante cualquier
 *       manipulación no hay resultado parcial.</li>
 *   <li>Formato del token: 43 caracteres Base64 URL-safe canónicos (32 bytes). No se normaliza.</li>
 * </ol>
 * No accede a base de datos, no llama a otros servicios, no publica eventos, no envía correos y no registra nada:
 * los logs los emite el llamador con identificadores técnicos. No comprueba el hash del token: eso corresponde a
 * Company Service al aceptar la invitación.
 */
@Component
public class InvitationTokenDecryptionService {

    private final DecryptionKeyProvider keys;
    private final InvitationDecryptionMetrics metrics;

    public InvitationTokenDecryptionService(DecryptionKeyProvider keys, InvitationDecryptionMetrics metrics) {
        this.keys = Objects.requireNonNull(keys, "keys");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    /**
     * @return el token, que el llamador debe cerrar ({@link DecryptedInvitationToken#close()})
     * @throws InvitationDecryptionException con el {@link DecryptionFailure} correspondiente
     */
    public DecryptedInvitationToken decrypt(EncryptedInvitationToken protectedToken, InvitationEncryptionContext context) {
        long start = System.nanoTime();
        try {
            DecryptedInvitationToken token = doDecrypt(protectedToken, context);
            metrics.success(Duration.ofNanos(System.nanoTime() - start));
            return token;
        } catch (InvitationDecryptionException e) {
            metrics.failure(e.failure(), Duration.ofNanos(System.nanoTime() - start));
            throw e;
        }
    }

    private DecryptedInvitationToken doDecrypt(EncryptedInvitationToken protectedToken, InvitationEncryptionContext context) {
        if (protectedToken == null) {
            throw new InvitationDecryptionException(DecryptionFailure.INVALID_PROTECTED_TOKEN);
        }
        if (context == null
            || !CompanyInvitationCreatedEvent.EVENT_TYPE.equals(context.eventType())
            || context.eventVersion() != CompanyInvitationCreatedEvent.EVENT_VERSION) {
            throw new InvitationDecryptionException(DecryptionFailure.INVALID_ENCRYPTION_CONTEXT);
        }
        try {
            InvitationTokenCipher.requireWellFormed(protectedToken);
        } catch (InvitationTokenCryptoException e) {
            throw new InvitationDecryptionException(map(e.reason()));
        }

        SecretKey key = keys.resolveDecryptionKey(protectedToken.keyId());

        byte[] plaintext;
        try {
            plaintext = InvitationTokenCipher.decryptToBytes(key, protectedToken, context);
        } catch (InvitationTokenCryptoException e) {
            throw new InvitationDecryptionException(map(e.reason()));
        }
        if (!InvitationTokenFormat.isWellFormed(plaintext)) {
            Arrays.fill(plaintext, (byte) 0);
            throw new InvitationDecryptionException(DecryptionFailure.INVALID_DECRYPTED_TOKEN);
        }
        return new DecryptedInvitationToken(plaintext);
    }

    static DecryptionFailure map(InvitationTokenCryptoException.Reason reason) {
        return switch (reason) {
            case UNSUPPORTED_ALGORITHM -> DecryptionFailure.UNSUPPORTED_ENCRYPTION_ALGORITHM;
            case INVALID_KEY -> DecryptionFailure.INVALID_DECRYPTION_KEY;
            case INVALID_KEY_ID -> DecryptionFailure.INVALID_KEY_ID;
            case INVALID_NONCE -> DecryptionFailure.INVALID_NONCE;
            case INVALID_CIPHERTEXT -> DecryptionFailure.INVALID_CIPHERTEXT;
            case AUTHENTICATION_FAILED -> DecryptionFailure.INVALID_AUTHENTICATION_TAG;
            case CRYPTO_PROVIDER_FAILURE -> DecryptionFailure.CRYPTO_PROVIDER_FAILURE;
            case INVALID_PLAINTEXT, UNSPECIFIED -> DecryptionFailure.INVALID_PROTECTED_TOKEN;
        };
    }
}
