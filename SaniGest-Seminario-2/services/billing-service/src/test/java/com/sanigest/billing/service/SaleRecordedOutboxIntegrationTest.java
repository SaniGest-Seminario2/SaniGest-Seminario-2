package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.UpdateInvoiceCommand;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.support.Invoices;
import com.sanigest.contract.billing.event.SaleRecordedEvent;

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

/** Issuing an invoice records in the outbox, in the same transaction, the sale for analytics. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class SaleRecordedOutboxIntegrationTest {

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
    void issuingRegistersOneSaleWithAllLinesAndNoPersonalData() {
        var key = UUID.randomUUID();
        var invoice = service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), key), WITH_TAX_ID, ITEMS,
            ACTOR);
        service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), key), WITH_TAX_ID, ITEMS, ACTOR);

        var rows = sales();
        assertEquals(1, rows.size());
        var row = rows.getFirst();
        assertEquals("10", row.get("partition_key"));
        assertEquals(invoice.getId().toString(), row.get("aggregate_id"));
        String payload = (String) row.get("payload");
        assertFalse(payload.contains(WITH_TAX_ID.name()));
        assertFalse(payload.contains("131000001"));

        var event = JSON.readValue(payload, SaleRecordedEvent.class);
        assertEquals(row.get("id").toString(), event.id());
        var data = event.data();
        assertEquals(invoice.getId(), data.saleId());
        assertEquals(10, data.companyId());
        assertEquals(CUSTOMER, data.customerId());
        assertEquals(ACTOR, data.createdBy());
        assertEquals("2026-12-20", data.issueDate());
        assertEquals(SaleRecordedEvent.PaymentCondition.CASH, data.paymentCondition());
        assertEquals(invoice.getTotal().setScale(2).toPlainString(), data.total());
        // Products and services: the sale includes both lines.
        assertEquals(2, data.lines().size());
        var product = data.lines().stream().filter(line -> line.productId().equals(PRODUCT)).findFirst().orElseThrow();
        assertEquals(SaleRecordedEvent.ItemType.PRODUCT, product.itemType());
        assertEquals("2", product.quantity());
        assertEquals("Resma papel carta", product.productName());
    }

    @Test
    void draftRegistersNothingUntilItIsIssued() {
        var draft = service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.DRAFT), UUID.randomUUID()),
            WITH_TAX_ID, ITEMS, ACTOR);
        assertTrue(sales().isEmpty());

        service.update(new UpdateInvoiceCommand(draft.getId(), draft.getVersion(), cash(10, InvoiceStatus.ISSUED)),
            WITH_TAX_ID, ITEMS, ACTOR);

        assertEquals(1, sales().size());
    }

    private List<Map<String, Object>> sales() {
        return jdbc.queryForList("SELECT id, partition_key, aggregate_id, payload::text AS payload FROM outbox_events "
            + "WHERE topic = ?", SaleRecordedEvent.DEFAULT_TOPIC);
    }
}
