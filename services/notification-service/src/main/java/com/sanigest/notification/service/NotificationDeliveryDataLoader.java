package com.sanigest.notification.service;

import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;

import java.util.Objects;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.enums.RenderingFailure;
import com.sanigest.notification.exceptions.NotificationRenderingException;

/**
 * Carga, en una transacción de <b>solo lectura</b> y corta (5 s), los datos que necesita un renderer y los copia en un
 * {@link NotificationDeliveryData}. Ninguna entidad sale de la transacción y no se modifica nada. El descifrado y el
 * renderizado ocurren después, sin transacción abierta.
 */
@Component
public class NotificationDeliveryDataLoader {

    private final NotificationRepository notifications;
    private final NotificationPayloadRepository payloads;
    private final TransactionOperations readOnly;

    @Autowired
    public NotificationDeliveryDataLoader(NotificationRepository notifications, NotificationPayloadRepository payloads,
                                          PlatformTransactionManager transactionManager) {
        this(notifications, payloads, readOnlyTemplate(transactionManager));
    }

    NotificationDeliveryDataLoader(NotificationRepository notifications, NotificationPayloadRepository payloads,
                                   TransactionOperations readOnly) {
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.payloads = Objects.requireNonNull(payloads, "payloads");
        this.readOnly = Objects.requireNonNull(readOnly, "readOnly");
    }

    /** @throws NotificationRenderingException {@link RenderingFailure#NOTIFICATION_NOT_FOUND} */
    public NotificationDeliveryData load(UUID notificationId) {
        Objects.requireNonNull(notificationId, "notificationId");
        return readOnly.execute(status -> NotificationDeliveryData.of(
            notifications.findById(notificationId)
                .orElseThrow(() -> new NotificationRenderingException(RenderingFailure.NOTIFICATION_NOT_FOUND)),
            payloads.findById(notificationId).orElse(null)));
    }

    private static TransactionOperations readOnlyTemplate(PlatformTransactionManager transactionManager) {
        var template = new TransactionTemplate(transactionManager);
        template.setReadOnly(true);
        template.setTimeout(5);
        return template;
    }
}
