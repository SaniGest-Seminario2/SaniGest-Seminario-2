package com.sanigest.notification.security;

import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;

import java.time.Clock;

import org.springframework.transaction.support.TransactionOperations;

/** Acceso de pruebas a constructores package-private, sin ampliar la API de producción. */
public final class SecurityTestAccess {

    private SecurityTestAccess() {}

    /** Token descifrado SINTÉTICO a partir de su texto (sin validar el formato: las pruebas negativas lo necesitan). */
    public static DecryptedInvitationToken token(String raw) {
        return new DecryptedInvitationToken(raw.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    /** Resolver sin transacción real (los repositorios son simulados o la prueba gestiona la suya). */
    public static NotificationSecretResolver resolver(NotificationRepository notifications,
                                                      NotificationPayloadRepository payloads,
                                                      InvitationTokenDecryptionService decryption, Clock clock) {
        return new NotificationSecretResolver(notifications, payloads, TransactionOperations.withoutTransaction(),
            decryption, clock);
    }
}
