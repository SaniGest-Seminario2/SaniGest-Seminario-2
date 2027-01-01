package com.sanigest.notification.enums.type;

/**
 * Delivery channel. Only channels the service will be able to process are declared; SMS, PUSH or
 * IN_APP will be added when their integration exists. It is persisted as text
 * ({@code EnumType.STRING}).
 */
public enum NotificationChannel {
    EMAIL
}
