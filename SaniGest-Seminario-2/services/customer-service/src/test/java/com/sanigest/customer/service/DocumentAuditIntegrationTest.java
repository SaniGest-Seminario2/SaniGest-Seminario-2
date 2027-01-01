package com.sanigest.customer.service;

import static com.sanigest.customer.support.CustomerCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.audit.event.DocumentAuditedEvent;
import com.sanigest.customer.config.PostgreSqlTestConfig;
import com.sanigest.customer.dtos.command.CreateCustomerCommand;
import com.sanigest.customer.dtos.command.UpdateCustomerCommand;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** What each operation on a customer leaves in the outbox for the company's audit log. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class DocumentAuditIntegrationTest {

    private static final UUID CREATOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID EDITOR = UUID.fromString("5a0d3c1e-7b42-4f6a-9e18-2c4d6e8f0a1b");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private CustomerService service;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void clean() {
        jdbc.update("TRUNCATE customers, outbox_events");
    }

    private List<DocumentAuditedEvent.Data> recorded() {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE topic = ? ORDER BY created_at", String.class,
            DocumentAuditedEvent.DEFAULT_TOPIC).stream().map(json -> JSON.readValue(json, DocumentAuditedEvent.class).data())
            .toList();
    }

    private List<String> recordedActions() {
        return recorded().stream().map(data -> data.action() + " " + data.documentType() + " " + data.documentNumber()).toList();
    }

    private DocumentAuditedEvent.Data last() {
        return recorded().getLast();
    }

    /** {@code before -> after} of each field. */
    private static Map<String, String> changesOf(DocumentAuditedEvent.Data data) {
        return data.changes().stream().collect(Collectors.toMap(DocumentAuditedEvent.Change::field,
            change -> change.before() + " -> " + change.after()));
    }

    private static CreateCustomerCommand withEmail(CreateCustomerCommand values, String email) {
        return new CreateCustomerCommand(values.companyId(), values.customerType(), values.fullName(), values.taxId(),
            values.primaryPhone(), email, values.secondaryPhone(), values.address(), values.province(), values.municipality(),
            values.country(), values.fiscalReceiptType(), values.paymentTerm(), values.category(), values.status(), values.notes());
    }

    @Test
    void changingTheTaxIdShowsWhoAndBothValues() {
        var created = service.create(individual(10, CEDULA), CREATOR);
        assertEquals(CREATOR, last().actorUserId());
        assertEquals("null -> " + CEDULA, changesOf(last()).get("taxId"));

        service.update(new UpdateCustomerCommand(created.getId(), created.getVersion(), individual(10, RNC)), EDITOR);

        assertEquals(List.of("CREATED CUSTOMER Juan Pérez", "UPDATED CUSTOMER Juan Pérez"), recordedActions());
        assertEquals(EDITOR, last().actorUserId());
        assertEquals(10, last().companyId());
        assertEquals(created.getId().toString(), last().documentId());
        assertEquals(Map.of("taxId", CEDULA + " -> " + RNC), changesOf(last()));
    }

    @Test
    void theEmailAndThePhonesAreNotTold() {
        var created = service.create(individual(10, CEDULA), CREATOR);
        service.update(new UpdateCustomerCommand(created.getId(), created.getVersion(),
            withEmail(individual(10, CEDULA), "otro@example.com")), EDITOR);

        assertEquals(Map.of("email", "null -> null"), changesOf(last()));
        String stored = String.join("", jdbc.queryForList("SELECT payload::text FROM outbox_events", String.class));
        assertFalse(stored.contains("@") || stored.contains("809-555-1234"), stored);
    }

    @Test
    void whatWasNotSavedIsNotRecorded() {
        var created = service.create(individual(10, CEDULA), CREATOR);
        service.update(new UpdateCustomerCommand(created.getId(), created.getVersion(), individual(10, CEDULA)), EDITOR);
        assertThrows(ServiceException.class, () -> service.create(individual(10, CEDULA), CREATOR));
        service.importAll(10, List.of(individual(10, RNC)), CREATOR, true);
        assertEquals(1, recorded().size());

        service.importAll(10, List.of(individual(10, RNC), individual(10, CEDULA)), CREATOR, false);
        assertEquals(2, recorded().size());
    }
}
