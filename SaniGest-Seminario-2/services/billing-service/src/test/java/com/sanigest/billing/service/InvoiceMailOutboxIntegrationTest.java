package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.UpdateInvoiceCommand;
import com.sanigest.billing.dtos.integration.InvoiceMailing;
import com.sanigest.billing.dtos.integration.InvoiceSender;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.support.Invoices;
import com.sanigest.contract.billing.event.InvoiceIssuedEvent;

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

/** Issuing with email records the email's event in the outbox, in the same transaction as the issue. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class InvoiceMailOutboxIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final InvoiceMailing MAILING = new InvoiceMailing("compras@duarte.example",
        new InvoiceSender("Ferretería Central", "ventas@central.example", true, "Gracias por su compra", "131000009", false, null,
            java.util.Set.of(), "en-US"));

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
    void issuingWithMailingRegistersTheInvoiceSnapshot() {
        var key = UUID.randomUUID();
        var invoice = service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), key), WITH_TAX_ID, ITEMS,
            ACTOR, MAILING);
        // Idempotent retry: it does not record another email.
        service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), key), WITH_TAX_ID, ITEMS, ACTOR,
            MAILING);

        var rows = mails();
        assertEquals(1, rows.size());
        var row = rows.getFirst();
        assertEquals(invoice.getId().toString(), row.get("partition_key"));
        var event = JSON.readValue((String) row.get("payload"), InvoiceIssuedEvent.class);
        assertEquals(InvoiceIssuedEvent.eventIdFor(invoice.getId()), event.eventId());
        var data = event.data();
        assertEquals(invoice.getNumber(), data.number());
        assertEquals(invoice.getNcf(), data.ncf());
        assertEquals(invoice.getIssueDate().toString(), data.issueDate());
        assertEquals(invoice.getTotal().setScale(2).toPlainString(), data.total());
        assertEquals(invoice.getCustomerName(), data.customerName());
        assertEquals("compras@duarte.example", data.recipientEmail());
        assertEquals("Ferretería Central", data.companyName());
        assertEquals("Gracias por su compra", data.invoiceFooter());
        assertEquals("131000009", data.companyTaxId());
        assertNull(data.electronic());
        assertNull(data.addedTaxes());
        assertEquals("es-DO", data.language(), "a tax document, although the company works in English");
    }

    @Test
    void theEmailSaysHowMuchOfTheTotalIsTipAndOtherTaxes() {
        service.create(new CreateInvoiceCommand(taxed(cash(10, InvoiceStatus.ISSUED), null, taxes("10.00", "0", "230.00")),
            UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR, MAILING);
        var data = JSON.readValue((String) mails().getFirst().get("payload"), InvoiceIssuedEvent.class).data();
        assertEquals("240.00", data.addedTaxes());
        assertEquals("2864.00", data.total());
    }

    @Test
    void withoutMailingOrAsDraftNoEmailIsRegistered() {
        service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), UUID.randomUUID()), WITH_TAX_ID,
            ITEMS, ACTOR);
        var draft = service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.DRAFT), UUID.randomUUID()),
            WITH_TAX_ID, ITEMS, ACTOR, MAILING);
        assertTrue(mails().isEmpty());

        service.update(new UpdateInvoiceCommand(draft.getId(), draft.getVersion(), cash(10, InvoiceStatus.ISSUED)),
            WITH_TAX_ID, ITEMS, ACTOR, MAILING);
        assertEquals(1, mails().size());
    }

    private List<Map<String, Object>> mails() {
        return jdbc.queryForList("SELECT partition_key, payload::text AS payload FROM outbox_events WHERE topic = ?",
            InvoiceIssuedEvent.DEFAULT_TOPIC);
    }
}
