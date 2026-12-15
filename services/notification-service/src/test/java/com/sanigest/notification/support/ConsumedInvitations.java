package com.sanigest.notification.support;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.entity.NotificationPayload;
import com.sanigest.notification.handlers.CompanyInvitationEventHandler;
import com.sanigest.notification.validation.EventValidator;
import com.sanigest.notification.metrics.InboxMetrics;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;
import com.sanigest.notification.security.DecryptionKeyProvider;
import com.sanigest.notification.metrics.InvitationDecryptionMetrics;
import com.sanigest.notification.security.InvitationTokenDecryptionService;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Lleva un evento JSON por el camino real del consumidor ({@link EventValidator} → {@link CompanyInvitationEventHandler})
 * y devuelve las entidades que se habrían persistido, sin base de datos. Sirve para probar el descifrado con
 * exactamente lo que guarda el servicio.
 */
public final class ConsumedInvitations {

    public record Consumed(Notification notification, NotificationPayload payload) {}

    private ConsumedInvitations() {}

    public static Consumed consume(String json, Instant now) {
        var notifications = mock(NotificationRepository.class);
        var payloads = mock(NotificationPayloadRepository.class);
        var savedNotification = new AtomicReference<Notification>();
        var savedPayload = new AtomicReference<NotificationPayload>();
        when(notifications.saveAndFlush(any())).thenAnswer(inv -> {
            savedNotification.set(inv.getArgument(0));
            return inv.getArgument(0);
        });
        when(payloads.saveAndFlush(any())).thenAnswer(inv -> {
            savedPayload.set(inv.getArgument(0));
            return inv.getArgument(0);
        });
        var handler = new CompanyInvitationEventHandler(notifications, payloads,
            mock(com.sanigest.notification.repository.InvitationObsolescenceRepository.class),
            new InboxMetrics(new SimpleMeterRegistry()));
        handler.handle(new EventValidator(EventValidator.DEFAULT_MAX_MESSAGE_BYTES).validate(json, null), now);
        return new Consumed(savedNotification.get(), savedPayload.get());
    }

    /** Repositorios simulados que devuelven exactamente estas entidades. */
    public static Repositories repositories(Notification notification, NotificationPayload payload) {
        var notifications = mock(NotificationRepository.class);
        var payloads = mock(NotificationPayloadRepository.class);
        if (notification != null) {
            when(notifications.findById(notification.getId())).thenReturn(Optional.of(notification));
            when(payloads.findById(notification.getId())).thenReturn(Optional.ofNullable(payload));
        }
        return new Repositories(notifications, payloads);
    }

    public record Repositories(NotificationRepository notifications, NotificationPayloadRepository payloads) {}

    public static InvitationTokenDecryptionService decryption(DecryptionKeyProvider keys, MeterRegistry registry) {
        return new InvitationTokenDecryptionService(keys, new InvitationDecryptionMetrics(registry));
    }

    public static Clock fixed(Instant now) {
        return Clock.fixed(now, java.time.ZoneOffset.UTC);
    }
}
