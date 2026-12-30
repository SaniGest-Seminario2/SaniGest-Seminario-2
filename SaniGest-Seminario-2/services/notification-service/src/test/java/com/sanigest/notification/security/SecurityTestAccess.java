package com.sanigest.notification.security;

import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;

import java.time.Clock;

import org.springframework.transaction.support.TransactionOperations;

/** Test access to package-private constructors, without extending the production API. */
public final class SecurityTestAccess {

    private SecurityTestAccess() {}

    /** SYNTHETIC decrypted token from its text (without validating the format: the negative tests need it). */
    public static DecryptedInvitationToken token(String raw) {
        return new DecryptedInvitationToken(raw.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    /** Resolver without a real transaction (the repositories are mocks or the test manages its own). */
    public static NotificationSecretResolver resolver(NotificationRepository notifications,
                                                      NotificationPayloadRepository payloads,
                                                      InvitationTokenDecryptionService decryption, Clock clock) {
        return new NotificationSecretResolver(notifications, payloads, TransactionOperations.withoutTransaction(),
            decryption, clock);
    }
}
