package com.sanigest.user.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sanigest.user.config.PostgreSqlTestConfig;
import com.sanigest.user.config.UserJpaTestConfig;
import com.sanigest.user.entity.IdentityAuditEvent;
import com.sanigest.user.enums.IdentityAuditAction;

import java.time.Instant;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code db/identity-audit-events.sql} contra PostgreSQL real: la auditoría de identidad es de solo inserción, el
 * script es idempotente (se ejecuta en cada arranque) y solo admite las acciones conocidas.
 */
@DataJpaTest
@ContextConfiguration(classes = UserJpaTestConfig.class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgreSqlTestConfig.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class IdentityAuditEventsSqlIntegrationTest {

    @Autowired
    private IdentityAuditEventRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void applyScriptTwice() {
        var populator = new ResourceDatabasePopulator(new ClassPathResource("db/identity-audit-events.sql"));
        populator.execute(dataSource);
        populator.execute(dataSource);
    }

    @Test
    void rowsCannotBeUpdatedDeletedOrTruncated() {
        var event = repository.save(new IdentityAuditEvent(Instant.parse("2026-01-01T12:00:00Z"),
            IdentityAuditAction.EMAIL_CHANGED, UUID.randomUUID(), "email", Instant.parse("2026-01-01T11:59:00Z"), null));

        assertThatThrownBy(() -> jdbc.update("UPDATE identity_audit_events SET changed_fields = 'x' WHERE id = ?",
            event.getId())).rootCause().hasMessageContaining("solo insercion");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM identity_audit_events WHERE id = ?", event.getId()))
            .rootCause().hasMessageContaining("solo insercion");
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE identity_audit_events"))
            .rootCause().hasMessageContaining("solo insercion");
        assertThat(jdbc.queryForObject("SELECT changed_fields FROM identity_audit_events WHERE id = ?", String.class,
            event.getId())).isEqualTo("email");
    }

    @Test
    void unknownActionsAreRejected() {
        assertThatThrownBy(() -> jdbc.update("""
            INSERT INTO identity_audit_events (id, occurred_at, action, user_id)
            VALUES (?, now(), 'PASSWORD_CHANGED', ?)""", UUID.randomUUID(), UUID.randomUUID()))
            .rootCause().hasMessageContaining("ck_identity_audit_events_action");
    }
}
