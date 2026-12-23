package com.sanigest.notification.entity;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.notification.enums.NotificationType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/**
 * Hibernate no actualiza notifications_type_check en una base existente: db/notifications.sql lo redefine y debe
 * listar todos los tipos, o las filas de un tipo nuevo se rechazan (PERSISTENCE_REJECTED) en bases ya creadas.
 */
class NotificationTypeConstraintTest {

    @Test
    void sqlConstraintListsEveryNotificationType() throws IOException {
        try (var in = getClass().getClassLoader().getResourceAsStream("db/notifications.sql")) {
            assertNotNull(in);
            String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            String constraint = sql.substring(sql.indexOf("ADD CONSTRAINT notifications_type_check"));
            constraint = constraint.substring(0, constraint.indexOf(';'));
            for (NotificationType type : NotificationType.values()) {
                assertTrue(constraint.contains("'" + type.name() + "'"), "falta " + type + " en notifications_type_check");
            }
        }
    }
}
