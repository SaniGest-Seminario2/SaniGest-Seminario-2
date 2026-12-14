package com.sanigest.notification.enums;

/**
 * Canal de entrega. Solo se declaran canales que el servicio podrá procesar; SMS, PUSH o IN_APP se
 * añadirán cuando exista su integración. Se persiste como texto ({@code EnumType.STRING}).
 */
public enum NotificationChannel {
    EMAIL
}
