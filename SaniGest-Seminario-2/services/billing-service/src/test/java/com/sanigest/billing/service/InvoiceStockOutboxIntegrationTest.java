package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.UpdateInvoiceCommand;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.support.Invoices;
import com.sanigest.contract.inventory.event.StockMovementEvent;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** Issuing an invoice records in the outbox, in the same transaction, its products going out. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class InvoiceStockOutboxIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private InvoiceService service;
    @Autowired private InvoiceRepository repository;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        Invoices.insertAccounts(jdbc);
        jdbc.update("DELETE FROM invoice_payments");
        jdbc.update("DELETE FROM payment_sequences");
        repository.deleteAll();
        jdbc.update("DELETE FROM invoice_sequences");
        jdbc.update("DELETE FROM ncf_sequences");
        NcfRanges.load(jdbc);
        jdbc.update("TRUNCATE outbox_events");
    }

    @Test
    void issuingOnCreateRegistersOneOutMovementWithOnlyProducts() {
        var key = UUID.randomUUID();
        var invoice = service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), key), WITH_TAX_ID, ITEMS,
            ACTOR);
        // Retry with the same key: it returns the existing invoice and does not record another movement.
        service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), key), WITH_TAX_ID, ITEMS, ACTOR);

        var rows = outbox();
        assertEquals(1, rows.size());
        var row = rows.getFirst();
        assertEquals("PENDING", row.get("status"));
        assertEquals(StockMovementEvent.DEFAULT_TOPIC, row.get("topic"));
        assertEquals("10", row.get("partition_key"));
        assertEquals(invoice.getId().toString(), row.get("aggregate_id"));

        var event = JSON.readValue((String) row.get("payload"), StockMovementEvent.class);
        assertEquals(StockMovementEvent.Direction.OUT, event.direction());
        assertEquals(10, event.companyId());
        assertEquals(StockMovementEvent.SourceType.SALES_INVOICE, event.source().type());
        assertEquals(invoice.getNumber(), event.source().documentNumber());
        assertEquals(ISSUE_DATE, event.documentDate());
        assertNull(event.partId());
        assertNull(event.lines().getFirst().cost());
        // The service (Instalación) does not move stock.
        assertEquals(1, event.lines().size());
        assertEquals(PRODUCT, event.lines().getFirst().productId());
        assertEquals(0, event.lines().getFirst().quantity().compareTo(new java.math.BigDecimal("2")));
        assertEquals(row.get("id").toString(), event.id());
    }

    @Test
    void aBoxTakesOutTheUnitsItHolds() {
        var line = lines().getFirst().withUnit("BOX", new java.math.BigDecimal("12"));
        var invoice = service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED).withLines(List.of(line)), UUID.randomUUID()),
            WITH_TAX_ID, ITEMS, ACTOR);

        var event = JSON.readValue((String) outbox().getFirst().get("payload"), StockMovementEvent.class);
        assertEquals(0, event.lines().getFirst().quantity().compareTo(new java.math.BigDecimal("24")));
        var saved = service.get(10, invoice.getId()).getLines().getFirst();
        assertEquals("BOX", saved.getUnit());
        assertEquals(new java.math.BigDecimal("12.000000"), saved.getUnitFactor());
        assertEquals(0, saved.getQuantity().compareTo(new java.math.BigDecimal("2")));
    }

    @Test
    void theMovementLeavesFromTheWarehouseOfTheInvoice() {
        UUID warehouse = UUID.randomUUID();
        var invoice = service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED).withWarehouse(warehouse),
            UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);

        assertEquals(warehouse, service.get(10, invoice.getId()).getWarehouseId());
        var event = JSON.readValue((String) outbox().getFirst().get("payload"), StockMovementEvent.class);
        assertEquals(warehouse, event.lines().getFirst().warehouseId());
    }

    @Test
    void draftRegistersNothingUntilItIsIssued() {
        var draft = service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.DRAFT), UUID.randomUUID()),
            WITH_TAX_ID, ITEMS, ACTOR);
        assertTrue(outbox().isEmpty());

        service.update(new UpdateInvoiceCommand(draft.getId(), draft.getVersion(), cash(10, InvoiceStatus.ISSUED)),
            WITH_TAX_ID, ITEMS, ACTOR);

        assertEquals(1, outbox().size());
    }

    @Test
    void invoiceWithOnlyServicesRegistersNothing() {
        var onlyService = new com.sanigest.billing.dtos.command.InvoiceCommand(10, CUSTOMER,
            com.sanigest.billing.enums.type.InvoiceReceiptType.CONSUMIDOR_FINAL, com.sanigest.billing.enums.type.PaymentCondition.CASH,
            ISSUE_DATE, null, null, InvoiceStatus.ISSUED, List.of(lines().get(1)), Invoices.paid(10),
            null, null, null);
        service.create(new CreateInvoiceCommand(onlyService, UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);

        assertTrue(outbox().isEmpty());
    }

    private List<Map<String, Object>> outbox() {
        return jdbc.queryForList("SELECT id, status, topic, partition_key, aggregate_id, payload::text AS payload "
            + "FROM outbox_events WHERE topic = ?", StockMovementEvent.DEFAULT_TOPIC);
    }
}
