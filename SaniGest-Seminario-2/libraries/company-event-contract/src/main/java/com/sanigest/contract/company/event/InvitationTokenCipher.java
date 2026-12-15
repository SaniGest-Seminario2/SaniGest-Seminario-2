package com.sanigest.contract.company.event;

import com.sanigest.contract.company.event.InvitationTokenCryptoException.Reason;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Cifrado autenticado del token de invitación, compartido por el productor (Company Service) y el consumidor
 * (Notification Service) para que ambos usen exactamente el mismo formato.
 * <ul>
 *   <li>AES-256-GCM ({@code AES/GCM/NoPadding} del JDK), clave de 32 bytes.</li>
 *   <li>Nonce aleatorio de 12 bytes ({@link SecureRandom}), nuevo en cada cifrado.</li>
 *   <li>Tag de 128 bits, añadido por el JDK al final del texto cifrado.</li>
 *   <li>AAD: {@link InvitationEncryptionContext#toAad()}.</li>
 *   <li>Texto plano: el token en UTF-8. Nonce y texto cifrado en Base64 estándar (RFC 4648 §4) con relleno.</li>
 * </ul>
 * Cada operación crea su propia instancia de {@link Cipher}: la clase no tiene estado y es segura entre hilos.
 * Cualquier fallo se informa con {@link InvitationTokenCryptoException}, un {@link Reason} y un mensaje genérico.
 * <p>
 * Al descifrar, nonce y texto cifrado deben estar en Base64 <b>canónico</b> (el que produce
 * {@link Base64#getEncoder()}): es exactamente lo que emite {@link #encrypt}, de modo que la exigencia no afecta a
 * eventos legítimos ya publicados y elimina representaciones alternativas del mismo material.
 */
public final class InvitationTokenCipher {

    public static final String ALGORITHM = "AES-256-GCM";
    public static final int KEY_BYTES = 32;
    public static final int NONCE_BYTES = 12;
    public static final int TAG_BITS = 128;
    public static final int TAG_BYTES = TAG_BITS / 8;
    /** Cota superior del token en claro que se acepta al descifrar (igual que la validación del consumidor). */
    public static final int MAX_PLAINTEXT_BYTES = 1024;

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    private InvitationTokenCipher() {}

    public static EncryptedInvitationToken encrypt(String keyId, SecretKey key, String rawToken,
                                                   InvitationEncryptionContext context, SecureRandom random) {
        Objects.requireNonNull(random, "random");
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        return encrypt(keyId, key, rawToken, context, nonce);
    }

    /** Con nonce explícito: solo para vectores de prueba. Reutilizar un nonce con la misma clave rompe GCM. */
    static EncryptedInvitationToken encrypt(String keyId, SecretKey key, String rawToken,
                                            InvitationEncryptionContext context, byte[] nonce) {
        requireKey(key);
        if (keyId == null || keyId.isBlank()) {
            throw new InvitationTokenCryptoException(Reason.INVALID_KEY_ID, "Identificador de clave inválido");
        }
        if (rawToken == null || rawToken.isEmpty()) {
            throw new InvitationTokenCryptoException(Reason.INVALID_PLAINTEXT, "No hay token que cifrar");
        }
        Objects.requireNonNull(context, "context");
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(context.toAad());
            byte[] ciphertext = cipher.doFinal(rawToken.getBytes(StandardCharsets.UTF_8));
            Base64.Encoder base64 = Base64.getEncoder();
            return new EncryptedInvitationToken(ALGORITHM, keyId, base64.encodeToString(nonce), base64.encodeToString(ciphertext));
        } catch (GeneralSecurityException e) {
            throw new InvitationTokenCryptoException(Reason.CRYPTO_PROVIDER_FAILURE, "No se pudo cifrar el token de invitación", e);
        }
    }

    /**
     * Descifra y verifica el token. Falla si la clave, el nonce, el texto cifrado o cualquier metadato del
     * contexto no coinciden con los usados al cifrar. Devuelve un {@link String} inmutable: los consumidores que
     * necesiten controlar la vida del secreto en memoria deben usar {@link #decryptToBytes}.
     */
    public static String decrypt(SecretKey key, EncryptedInvitationToken token, InvitationEncryptionContext context) {
        byte[] plaintext = decryptToBytes(key, token, context);
        try {
            return new String(plaintext, StandardCharsets.UTF_8);
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    /**
     * Igual que {@link #decrypt}, pero devuelve los bytes UTF-8 del token en un arreglo nuevo cuya propiedad pasa
     * al llamador, que debe sobrescribirlo cuando deje de necesitarlo.
     * <p>
     * {@code doFinal} de GCM verifica el tag antes de devolver nada: ante un fallo de autenticación no se
     * obtiene texto plano parcial.
     *
     * @throws InvitationTokenCryptoException con el {@link Reason} correspondiente
     */
    public static byte[] decryptToBytes(SecretKey key, EncryptedInvitationToken token, InvitationEncryptionContext context) {
        requireKey(key);
        Objects.requireNonNull(context, "context");
        Decoded decoded = decode(token);
        byte[] aad = context.toAad();
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, decoded.nonce()));
            cipher.updateAAD(aad);
            return cipher.doFinal(decoded.ciphertext());
        } catch (AEADBadTagException e) {
            // Datos manipulados, clave o AAD distintos. Sin causa: no aporta nada y no debe registrarse.
            throw new InvitationTokenCryptoException(Reason.AUTHENTICATION_FAILED, "No se pudo verificar el token de invitación");
        } catch (GeneralSecurityException e) {
            throw new InvitationTokenCryptoException(Reason.CRYPTO_PROVIDER_FAILURE, "No se pudo descifrar el token de invitación");
        } finally {
            Arrays.fill(aad, (byte) 0);
        }
    }

    /**
     * Comprueba la estructura del material cifrado sin clave ni descifrado: algoritmo soportado, nonce de 12 bytes
     * y texto cifrado de longitud válida, ambos en Base64 canónico. Permite rechazar material mal formado antes de
     * resolver una clave. <b>No</b> prueba autenticidad: eso solo lo hace el tag GCM en {@link #decryptToBytes}.
     *
     * @throws InvitationTokenCryptoException UNSUPPORTED_ALGORITHM, INVALID_NONCE o INVALID_CIPHERTEXT
     */
    public static void requireWellFormed(EncryptedInvitationToken token) {
        decode(token);
    }

    private record Decoded(byte[] nonce, byte[] ciphertext) {}

    private static Decoded decode(EncryptedInvitationToken token) {
        Objects.requireNonNull(token, "token");
        if (!ALGORITHM.equals(token.algorithm())) {
            throw new InvitationTokenCryptoException(Reason.UNSUPPORTED_ALGORITHM, "Algoritmo de cifrado no soportado");
        }
        byte[] nonce = canonicalBase64(token.nonce());
        if (nonce == null || nonce.length != NONCE_BYTES) {
            throw new InvitationTokenCryptoException(Reason.INVALID_NONCE, "Token cifrado con formato inválido");
        }
        byte[] ciphertext = canonicalBase64(token.ciphertext());
        if (ciphertext == null || ciphertext.length <= TAG_BYTES || ciphertext.length > TAG_BYTES + MAX_PLAINTEXT_BYTES) {
            throw new InvitationTokenCryptoException(Reason.INVALID_CIPHERTEXT, "Token cifrado con formato inválido");
        }
        return new Decoded(nonce, ciphertext);
    }

    /** Base64 estándar con relleno en forma canónica, o {@code null} si no lo es. */
    private static byte[] canonicalBase64(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(text);
            return Base64.getEncoder().encodeToString(bytes).equals(text) ? bytes : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static void requireKey(SecretKey key) {
        if (key == null || !"AES".equalsIgnoreCase(key.getAlgorithm())) {
            throw new InvitationTokenCryptoException(Reason.INVALID_KEY, "Clave de cifrado inválida");
        }
        byte[] encoded = key.getEncoded();
        boolean valid = encoded != null && encoded.length == KEY_BYTES;
        if (encoded != null) {
            Arrays.fill(encoded, (byte) 0);
        }
        if (!valid) {
            throw new InvitationTokenCryptoException(Reason.INVALID_KEY, "La clave de cifrado debe tener 256 bits");
        }
    }
}
