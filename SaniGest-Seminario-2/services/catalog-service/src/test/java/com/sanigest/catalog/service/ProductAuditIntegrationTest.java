package com.sanigest.catalog.service;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.dtos.command.UpdateProductCommand;
import com.sanigest.contract.audit.event.DocumentAuditedEvent;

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

/** What each operation on a product leaves in the outbox for the company's audit log. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class ProductAuditIntegrationTest {

    private static final UUID CREATOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID EDITOR = UUID.fromString("5a0d3c1e-7b42-4f6a-9e18-2c4d6e8f0a1b");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private ProductService service;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void clean() {
        jdbc.update("TRUNCATE products, warehouses, product_sku_counters, outbox_events CASCADE");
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

    @Test
    void changingTheCostShowsWhoAndBothValues() {
        var created = service.create(tracked(10, "Laptop", "LAP-1", "5", "1"), CREATOR);
        assertEquals(CREATOR, last().actorUserId());
        assertEquals("null -> 1250.00", changesOf(last()).get("price"));
        assertEquals("null -> 5", changesOf(last()).get("initialStock"));

        var updated = service.update(new UpdateProductCommand(created.getId(), created.getVersion(),
            withCost(tracked(10, "Laptop", "LAP-1", "5", "1"), "900.00")), EDITOR);
        assertEquals(List.of("CREATED PRODUCT LAP-1", "UPDATED PRODUCT LAP-1"), recordedActions());
        assertEquals(EDITOR, last().actorUserId());
        assertEquals(created.getId().toString(), last().documentId());
        assertEquals(Map.of("cost", "850.00 -> 900.00"), changesOf(last()));

        service.update(new UpdateProductCommand(created.getId(), updated.getVersion(),
            withCost(tracked(10, "Laptop", "LAP-1", "5", "1"), "900.00")), EDITOR);
        assertEquals(2, recorded().size(), "saving without changes");
    }

    @Test
    void importingRecordsOnlyWhatWasCreated() {
        service.create(service(10, "Asesoría", "SRV-1"), CREATOR);
        var rows = List.of(service(10, "Asesoría", "SRV-1"), service(10, "Instalación", "SRV-2"));
        service.importAll(10, rows, CREATOR, true);
        service.importAll(10, rows, CREATOR, false);
        assertEquals(List.of("CREATED PRODUCT SRV-1", "CREATED PRODUCT SRV-2"), recordedActions());
    }
}
