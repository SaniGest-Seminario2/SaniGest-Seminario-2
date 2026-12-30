package com.sanigest.notification.entity;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.notification.enums.NotificationType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/**
 * Hibernate does not update notifications_type_check in an existing database: db/notifications.sql redefines it
 * and must list all the types, or the rows of a new type are rejected (PERSISTENCE_REJECTED) in already created
 * databases.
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
                assertTrue(constraint.contains("'" + type.name() + "'"), "missing " + type + " in notifications_type_check");
            }
        }
    }
}
