package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sanigest.billing.client.ReminderDirectoryClient;
import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.OpeningReceivable;
import com.sanigest.billing.dtos.command.RegisterPaymentCommand;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.integration.InvoiceMailing;
import com.sanigest.billing.dtos.integration.InvoiceSender;
import com.sanigest.billing.enums.type.PaymentMethod;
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
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import tools.jackson.databind.json.JsonMapper;

/** Automatic reminders on a real PostgreSQL: who is due for one each day, without repeats and with retries. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class AutomaticReminderServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate MONDAY = LocalDate.parse("2027-01-25");
    private static final LocalDate TUESDAY = MONDAY.plusDays(1);
    private static final InvoiceSender SENDER = new InvoiceSender("Ferretería Central", null, false, null, "131000009", false);
    private static final InvoiceCustomer OTHER = new InvoiceCustomer(UUID.randomUUID(), "Ana Pérez", null, true);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @MockitoBean private ReminderDirectoryClient directory;
    @Autowired private AutomaticReminderService automatic;
    @Autowired private ReminderSettingsService settings;
    @Autowired private CollectionReminderService reminders;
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
        for (var table : List.of("payment_sequences", "outbox_events", "reminder_settings")) {
            jdbc.update("DELETE FROM " + table);
        }
        when(directory.findSender(anyLong())).thenReturn(Optional.of(SENDER));
        when(directory.customerEmail(anyLong(), any())).thenReturn(Optional.of("cliente@example.com"));
    }

    private UUID account(InvoiceCustomer customer, String number, LocalDate dueDate) {
        openings.importAll(10, List.of(new OpeningReceivable(customer.taxId(), customer.name(), number,
            LocalDate.parse("2026-11-01"), dueDate, new BigDecimal("100.00"), BigDecimal.ZERO.setScale(2))),
            List.of(customer), ACTOR, false);
        return repository.findAll().stream().filter(invoice -> invoice.getNumber().equals(number)).findFirst()
            .orElseThrow().getId();
    }

    private void schedule(Integer... days) {
        settings.update(10, List.of(days), ACTOR, MONDAY);
    }

    /** Each email's numbers, in sending order. */
    private List<List<String>> emails() {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE topic = ? ORDER BY created_at", String.class,
            CollectionReminderEvent.DEFAULT_TOPIC).stream()
            .map(payload -> JSON.readValue(payload, CollectionReminderEvent.class))
            .map(collectionReminderEvent -> collectionReminderEvent.data().documents().stream().map(Document::number)
                .toList()).toList();
    }

    @Test
    void eachCustomerGetsOneEmailWithWhatIsDueThatDay() {
        account(WITH_TAX_ID, "ANTES", TUESDAY.plusDays(3));
        account(WITH_TAX_ID, "HOY", TUESDAY);
        account(OTHER, "SIETE", TUESDAY.minusDays(7));
        account(OTHER, "OCHO", TUESDAY.minusDays(8));
        schedule(7, -3, 0);
        assertEquals(List.of(-3, 0, 7), settings.getReminderDays(10));

        automatic.sendDueReminders(10, TUESDAY);

        assertEquals(2, emails().size());
        assertTrue(emails().containsAll(List.of(List.of("HOY", "ANTES"), List.of("SIETE"))));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM collection_reminders WHERE sent_by IS NOT NULL", Integer.class));
        // The same day is not processed again.
        assertTrue(settings.findPendingCompanies(TUESDAY).isEmpty());
        automatic.sendDueReminders(10, TUESDAY);
        assertEquals(2, emails().size());
    }

    @Test
    void turningThemOnDoesNotSendAnythingThatDay() {
        account(WITH_TAX_ID, "A-1", MONDAY);
        schedule(0);
        assertTrue(settings.findPendingCompanies(MONDAY).isEmpty());
        automatic.sendDueReminders(10, MONDAY);
        automatic.sendDueReminders(10, TUESDAY);
        assertTrue(emails().isEmpty());
    }

    @Test
    void withoutDaysTheyAreOff() {
        account(WITH_TAX_ID, "A-1", TUESDAY);
        schedule(0);
        schedule();
        assertTrue(settings.findPendingCompanies(TUESDAY).isEmpty());
        automatic.sendDueReminders(10, TUESDAY);
        assertTrue(emails().isEmpty());
        verifyNoInteractions(directory);
    }

    @Test
    void neitherPaidNorAlreadyRemindedAccountsAreIncluded() {
        var paid = account(WITH_TAX_ID, "PAGADA", TUESDAY);
        receivables.register(new RegisterPaymentCommand(10, paid, new BigDecimal("100.00"), MONDAY, PaymentMethod.TRANSFER,
            Invoices.account(10), "TRX-1", null, repository.findById(paid).orElseThrow().getVersion(), UUID.randomUUID(),
            new BigDecimal("0"), new BigDecimal("0")), ACTOR, "Ana", MONDAY, "REC-");
        var manual = account(WITH_TAX_ID, "A MANO", TUESDAY);
        reminders.send(10, manual, false, new InvoiceMailing("cliente@example.com", SENDER), ACTOR, TUESDAY);
        account(OTHER, "PENDIENTE", TUESDAY);
        schedule(0);

        automatic.sendDueReminders(10, TUESDAY);

        assertEquals(List.of(List.of("A MANO"), List.of("PENDIENTE")), emails());
    }

    @Test
    void aFailureIsRetriedWithoutRepeatingTheEmailsAlreadySent() {
        account(WITH_TAX_ID, "A-1", TUESDAY);
        account(OTHER, "B-1", TUESDAY);
        schedule(0);
        when(directory.customerEmail(10, OTHER.id()))
            .thenThrow(new ServiceException(ErrorCode.UNAVAILABLE, "The customers service is not available"));

        automatic.sendDueReminders(10, TUESDAY);
        assertEquals(List.of(List.of("A-1")), emails());
        assertEquals(List.of(10L), settings.findPendingCompanies(TUESDAY));

        // It recovers the next day: only the one that failed is missing.
        reset(directory);
        when(directory.findSender(10)).thenReturn(Optional.of(SENDER));
        when(directory.customerEmail(anyLong(), any())).thenReturn(Optional.of("cliente@example.com"));
        automatic.sendDueReminders(10, TUESDAY.plusDays(1));
        assertEquals(List.of(List.of("A-1"), List.of("B-1")), emails());
        assertTrue(settings.findPendingCompanies(TUESDAY.plusDays(1)).isEmpty());
    }

    @Test
    void afterALongOutageOnlyTheLastDaysAreRecovered() {
        account(WITH_TAX_ID, "VIEJA", TUESDAY);
        account(WITH_TAX_ID, "RECIENTE", TUESDAY.plusDays(8));
        schedule(0);
        automatic.sendDueReminders(10, TUESDAY.plusDays(10));
        assertEquals(List.of(List.of("RECIENTE")), emails());
    }

    @Test
    void aCustomerWithoutEmailOrAPlanWithoutRemindersSendsNothing() {
        account(WITH_TAX_ID, "A-1", TUESDAY);
        schedule(0);
        when(directory.customerEmail(anyLong(), any())).thenReturn(Optional.empty());
        automatic.sendDueReminders(10, TUESDAY);
        assertTrue(settings.findPendingCompanies(TUESDAY).isEmpty());

        account(WITH_TAX_ID, "A-2", TUESDAY.plusDays(1));
        when(directory.customerEmail(anyLong(), any())).thenReturn(Optional.of("cliente@example.com"));
        when(directory.findSender(10)).thenReturn(Optional.empty());
        automatic.sendDueReminders(10, TUESDAY.plusDays(1));
        assertTrue(settings.findPendingCompanies(TUESDAY.plusDays(1)).isEmpty());
        assertTrue(emails().isEmpty());
    }
}
