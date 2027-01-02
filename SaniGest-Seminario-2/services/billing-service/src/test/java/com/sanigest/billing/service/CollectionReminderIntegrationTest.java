package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.OpeningReceivable;
import com.sanigest.billing.dtos.command.RegisterPaymentCommand;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.integration.InvoiceMailing;
import com.sanigest.billing.dtos.integration.InvoiceSender;
import com.sanigest.billing.dtos.view.SentReminder;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.exceptions.CollectionReminderErrors;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.PaymentRepository;
import com.sanigest.billing.support.Invoices;
import com.sanigest.contract.billing.event.CollectionReminderEvent;
import com.sanigest.contract.billing.event.CollectionReminderEvent.Document;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** Payment reminders on a real PostgreSQL: which receivables the email covers and one a day per receivable. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class CollectionReminderIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate TODAY = LocalDate.parse("2027-01-25");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final InvoiceMailing MAILING = new InvoiceMailing("compras@duarte.example",
        new InvoiceSender("Ferretería Central", "ventas@central.example", false, null, "131000009", false, null,
            java.util.Set.of(), "en-US"));

    @Autowired private CollectionReminderService service;
    @Autowired private OpeningReceivableService openings;
    @Autowired private ReceivableService receivables;
    @Autowired private InvoiceRepository repository;
    @Autowired private PaymentRepository payments;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void clean() {
        Invoices.insertAccounts(jdbc);
        payments.deleteAll();
        repository.deleteAll();
        for (var table : List.of("payment_sequences", "outbox_events")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    private UUID account(InvoiceCustomer customer, String number, String dueDate, String balance) {
        openings.importAll(10, List.of(new OpeningReceivable(customer.taxId(), customer.name(), number,
            LocalDate.parse("2026-11-01"), LocalDate.parse(dueDate), new BigDecimal(balance), BigDecimal.ZERO.setScale(2))),
            List.of(customer), ACTOR, false);
        return repository.findAll().stream().filter(invoice -> invoice.getNumber().equals(number)).findFirst()
            .orElseThrow().getId();
    }

    private SentReminder send(UUID invoiceId, boolean includeOverdue, LocalDate day) {
        return service.send(10, invoiceId, includeOverdue, MAILING, ACTOR, day);
    }

    private static String rejected(ErrorCode code, Runnable call) {
        var exception = assertThrows(ServiceException.class, call::run);
        assertEquals(code, exception.getCode());
        return exception.getMessage();
    }

    private List<CollectionReminderEvent> events() {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE topic = ? ORDER BY created_at", String.class,
            CollectionReminderEvent.DEFAULT_TOPIC).stream()
            .map(payload -> JSON.readValue(payload, CollectionReminderEvent.class)).toList();
    }

    @Test
    void remindsOneAccountOncePerDay() {
        var id = account(WITH_TAX_ID, "A-1", "2027-02-10", "1180.00");
        assertNull(receivables.get(10, id, true, TODAY).lastReminderOn());

        assertEquals(new SentReminder("compras@duarte.example", 1, new BigDecimal("1180.00"), TODAY), send(id, false, TODAY));
        assertEquals(CollectionReminderErrors.ALREADY_SENT, rejected(ErrorCode.INVALID_ARGUMENT, () -> send(id, true, TODAY)));
        send(id, false, TODAY.plusDays(1));

        assertEquals(TODAY.plusDays(1), receivables.get(10, id, true, TODAY).lastReminderOn());
        var sent = events();
        assertEquals(2, sent.size());
        assertEquals(CollectionReminderEvent.eventIdFor(id, "2027-01-25"), sent.getFirst().eventId());
        assertEquals(new CollectionReminderEvent.Data(id, 10, "2027-01-25", "Comercial Duarte SRL", "compras@duarte.example",
            "Ferretería Central", "ventas@central.example", "131000009",
            List.of(new Document("A-1", "2027-02-10", "1180.00")), "1180.00", "en-US"), sent.getFirst().data());
    }

    @Test
    void canIncludeEverythingTheCustomerHasOverdue() {
        var other = new InvoiceCustomer(UUID.randomUUID(), "Otro", null, true);
        var current = account(WITH_TAX_ID, "A-3", "2027-02-10", "30.00");
        account(WITH_TAX_ID, "A-2", "2027-01-10", "20.00");
        var oldest = account(WITH_TAX_ID, "A-1", "2026-12-10", "10.00");
        account(WITH_TAX_ID, "A-4", "2027-03-10", "40.00");
        account(other, "B-1", "2026-12-10", "99.00");

        assertEquals(new BigDecimal("60.00"), send(current, true, TODAY).total());

        assertEquals(List.of("A-1", "A-2", "A-3"), events().getFirst().data().documents().stream().map(Document::number).toList());
        // The included ones also count as reminded today.
        assertEquals(TODAY, receivables.get(10, oldest, true, TODAY).lastReminderOn());
        rejected(ErrorCode.INVALID_ARGUMENT, () -> send(oldest, false, TODAY));
        assertEquals(1, events().size());
    }

    @Test
    void anEmailCarriesAtMostTheOldestAccountsThatFit() {
        IntStream.range(0, 30).forEach(index -> account(WITH_TAX_ID, "V-" + (10 + index),
            LocalDate.parse("2026-12-01").plusDays(index)
            .toString(), "1.00"));
        var current = account(WITH_TAX_ID, "A-1", "2027-02-10", "5.00");

        assertEquals(CollectionReminderEvent.MAX_DOCUMENTS, send(current, true, TODAY).documents());

        var numbers = events().getFirst().data().documents().stream().map(Document::number).toList();
        assertEquals("V-10", numbers.getFirst());
        assertEquals("A-1", numbers.getLast());
    }

    @Test
    void twoClicksSendOneEmail() throws Exception {
        var id = account(WITH_TAX_ID, "A-1", "2027-01-10", "100.00");
        Callable<Boolean> click = () -> {
            try {
                send(id, true, TODAY);
                return true;
            } catch (ServiceException exception) {
                return false;
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = pool.invokeAll(List.of(click, click));
            assertNotEquals(results.get(0).get(), results.get(1).get());
        }
        assertEquals(1, events().size());
    }

    @Test
    void paidOrForeignAccountsAreNotReminded() {
        var id = account(WITH_TAX_ID, "A-1", "2027-01-10", "100.00");
        assertThrows(ServiceException.class, () -> service.customerOf(11, id));
        rejected(ErrorCode.NOT_FOUND, () -> service.send(11, id, false, MAILING, ACTOR, TODAY));
        rejected(ErrorCode.NOT_FOUND, () -> service.send(10, UUID.randomUUID(), false, MAILING, ACTOR, TODAY));

        receivables.register(new RegisterPaymentCommand(10, id, new BigDecimal("100.00"), TODAY, PaymentMethod.TRANSFER,
            Invoices.account(10), "TRX-1", null, repository.findById(id).orElseThrow().getVersion(), UUID.randomUUID(),
            new BigDecimal("0"), new BigDecimal("0")), ACTOR, "Ana", TODAY, "REC-");
        assertEquals(CollectionReminderErrors.NO_BALANCE, rejected(ErrorCode.INVALID_ARGUMENT, () -> send(id, false, TODAY)));
        assertTrue(events().isEmpty());
    }

    @Test
    void aRemindedOpeningBalanceCanStillBeDeleted() {
        var id = account(WITH_TAX_ID, "A-1", "2027-01-10", "100.00");
        send(id, false, TODAY);
        openings.delete(10, id, ACTOR);
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM collection_reminders", Integer.class));
    }
}
