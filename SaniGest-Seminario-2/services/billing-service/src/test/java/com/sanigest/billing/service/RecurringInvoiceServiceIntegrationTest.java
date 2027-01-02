package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.RecurringInvoiceCommand;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.query.RecurringInvoiceQuery;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.RecurringInvoice;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.status.RecurringInvoiceStatus;
import com.sanigest.billing.enums.type.IncomeType;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.RecurrenceFrequency;
import com.sanigest.billing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.billing.exceptions.RecurringInvoiceErrors;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.ProductUsageRepository;
import com.sanigest.billing.repository.RecurringInvoiceRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.LocalDate;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Real persistence in PostgreSQL with the schema of the Flyway migrations. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class RecurringInvoiceServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate JAN_31 = LocalDate.parse("2027-01-31");

    @Autowired private RecurringInvoiceService service;
    @Autowired private InvoiceService invoices;
    @Autowired private ProductUsageRepository usage;
    @Autowired private RecurringInvoiceRepository repository;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void clean() {
        // Each table points to the other.
        jdbc.update("UPDATE recurring_invoices SET last_invoice_id = NULL, last_invoice_number = NULL");
        jdbc.update("DELETE FROM invoice_payments");
        invoiceRepository.deleteAll();
        repository.deleteAll();
        jdbc.update("DELETE FROM invoice_sequences");
    }

    private static RecurringInvoiceCommand values(LocalDate next, LocalDate end, int creditDays) {
        return new RecurringInvoiceCommand(10, CUSTOMER, RecurrenceFrequency.MONTHLY, next, end, creditDays, "Iguala", lines(),
            IncomeType.RENTAL);
    }

    private RecurringInvoice create(InvoiceCustomer customer, LocalDate next, LocalDate end, int creditDays) {
        return service.create(values(next, end, creditDays), customer, ITEMS, UUID.randomUUID(), ACTOR);
    }

    /** Like the automatic task: all the dates that have already come. */
    private int createDrafts(UUID id, LocalDate today) {
        int created = 0;
        while (service.createDueDraft(id, today)) created++;
        return created;
    }

    private List<Invoice> drafts() {
        return invoiceRepository.findAll().stream().sorted(Comparator.comparing(Invoice::getNumber)).toList();
    }

    private static void assertConflict(String message, Executable call) {
        var exception = assertThrows(ServiceException.class, call);
        assertEquals(ErrorCode.ALREADY_EXISTS, exception.getCode());
        assertEquals(message, exception.getMessage());
    }

    /** And so do the drafts that it creates, without it. */
    @Test
    void aRecurringInvoiceUsesItsItems() {
        var recurring = create(WITH_TAX_ID, JAN_31, null, 15);
        assertTrue(usage.isInUse(10, PRODUCT));
        assertFalse(usage.isInUse(11, PRODUCT));
        createDrafts(recurring.getId(), JAN_31);
        jdbc.update("DELETE FROM recurring_invoice_lines");
        assertTrue(usage.isInUse(10, PRODUCT));
    }

    @Test
    void createsADraftOnItsDateWithTheAgreedLines() {
        var recurring = create(WITH_TAX_ID, JAN_31, null, 15);
        assertEquals(List.of(), service.dueIds(JAN_31.minusDays(1), 10));
        assertEquals(0, createDrafts(recurring.getId(), JAN_31.minusDays(1)));
        assertEquals(List.of(recurring.getId()), service.dueIds(JAN_31, 10));
        assertEquals(1, createDrafts(recurring.getId(), JAN_31));

        var saved = service.get(10, recurring.getId());
        var draft = invoices.get(10, saved.getLastInvoiceId());
        assertEquals("FAC-000001", saved.getLastInvoiceNumber());
        assertEquals(InvoiceStatus.DRAFT, draft.getStatus());
        assertNull(draft.getNcf());
        assertEquals(IncomeType.RENTAL, draft.getIncomeType());
        assertEquals(InvoiceReceiptType.CREDITO_FISCAL, draft.getReceiptType());
        assertEquals(PaymentCondition.CREDIT, draft.getPaymentCondition());
        assertEquals(JAN_31, draft.getIssueDate());
        assertEquals(JAN_31.plusDays(15), draft.getDueDate());
        assertEquals("Iguala", draft.getNotes());
        assertEquals(recurring.getTotal(), draft.getTotal());
        assertEquals(recurring.getId(), draft.getRecurringInvoiceId());
        assertEquals(ACTOR, draft.getCreatedBy());
    }

    @Test
    void catchesUpEveryMissedDateAndReturnsToTheAgreedDay() {
        var recurring = create(WITHOUT_TAX_ID, JAN_31, null, 0);
        assertEquals(3, createDrafts(recurring.getId(), LocalDate.parse("2027-04-15")));
        assertEquals(List.of("2027-01-31", "2027-02-28", "2027-03-31"),
            drafts().stream().map(invoice -> invoice.getIssueDate().toString()).toList());
        assertEquals(LocalDate.parse("2027-04-30"), service.get(10, recurring.getId()).getNextDate());
        assertEquals(PaymentCondition.CASH, drafts().getFirst().getPaymentCondition());
        assertNull(drafts().getFirst().getDueDate());
        assertEquals(InvoiceReceiptType.CONSUMIDOR_FINAL, drafts().getFirst().getReceiptType());
    }

    @Test
    void savingAShortMonthDateUntouchedKeepsTheAgreedDay() {
        var recurring = create(WITH_TAX_ID, JAN_31, null, 0);
        createDrafts(recurring.getId(), JAN_31);
        var february = service.get(10, recurring.getId());
        assertEquals(LocalDate.parse("2027-02-28"), february.getNextDate());
        service.update(recurring.getId(), february.getVersion(), values(february.getNextDate(), null, 0), WITH_TAX_ID, ITEMS, ACTOR);
        createDrafts(recurring.getId(), february.getNextDate());
        assertEquals(LocalDate.parse("2027-03-31"), service.get(10, recurring.getId()).getNextDate());
    }

    @Test
    void finishesAfterItsEndDateAndAnEditReactivatesIt() {
        var recurring = create(WITH_TAX_ID, JAN_31, LocalDate.parse("2027-02-28"), 0);
        assertEquals(2, createDrafts(recurring.getId(), LocalDate.parse("2027-06-01")));
        var finished = service.get(10, recurring.getId());
        assertEquals(RecurringInvoiceStatus.FINISHED, finished.getStatus());
        assertConflict(RecurringInvoiceErrors.WRONG_STATUS,
            () -> service.changeStatus(10, finished.getId(), finished.getVersion(), true, JAN_31, ACTOR));

        var extended = service.update(finished.getId(), finished.getVersion(),
            values(LocalDate.parse("2027-06-05"), null, 0), WITH_TAX_ID, ITEMS, ACTOR);
        assertEquals(RecurringInvoiceStatus.ACTIVE, extended.getStatus());
    }

    @Test
    void aPausedOneCreatesNothingAndSkipsTheMissedDatesWhenResumed() {
        var recurring = create(WITH_TAX_ID, JAN_31, null, 0);
        var paused = service.changeStatus(10, recurring.getId(), recurring.getVersion(), true, JAN_31, ACTOR);
        assertEquals(List.of(), service.dueIds(JAN_31, 10));
        assertEquals(0, createDrafts(recurring.getId(), JAN_31));
        assertConflict(RecurringInvoiceErrors.VERSION_CONFLICT,
            () -> service.changeStatus(10, recurring.getId(), recurring.getVersion(), false, JAN_31, ACTOR));

        var resumed = service.changeStatus(10, recurring.getId(), paused.getVersion(), false, LocalDate.parse("2027-03-10"), ACTOR);
        assertEquals(RecurringInvoiceStatus.ACTIVE, resumed.getStatus());
        assertEquals(LocalDate.parse("2027-03-31"), resumed.getNextDate());
        assertEquals(0, invoiceRepository.count());
    }

    @Test
    void twoInstancesDoNotDuplicateADraft() throws Exception {
        var recurring = create(WITH_TAX_ID, JAN_31, null, 0);
        try (var pool = Executors.newFixedThreadPool(4)) {
            Callable<Boolean> create = () -> service.createDueDraft(recurring.getId(), JAN_31);
            int created = 0;
            for (var result : pool.invokeAll(Collections.nCopies(4, create))) if (result.get()) created++;
            assertEquals(1, created);
        }
        assertEquals(1, invoiceRepository.count());
    }

    @Test
    void theSameKeyDoesNotCreateTwoAndTheListFilters() {
        UUID key = UUID.randomUUID();
        var first = service.create(values(JAN_31, null, 0), WITHOUT_TAX_ID, ITEMS, key, ACTOR);
        assertThrows(DuplicateIdempotencyKeyException.class,
            () -> service.create(values(JAN_31, null, 0), WITHOUT_TAX_ID, ITEMS, key, ACTOR));
        assertEquals(first.getId(), service.findByIdempotencyKey(10, key).orElseThrow().getId());
        assertThrows(ServiceException.class, () -> service.get(11, first.getId()));

        assertEquals(List.of(first.getId()), listed(10, RecurringInvoiceStatus.ACTIVE, "angel"));
        assertEquals(List.of(), listed(10, RecurringInvoiceStatus.PAUSED, ""));
        assertEquals(List.of(), listed(11, null, ""));
    }

    private List<UUID> listed(long companyId, RecurringInvoiceStatus status, String text) {
        return service.list(new RecurringInvoiceQuery(companyId, 0, 20, text, status), RecurringInvoice::getId).items();
    }

    @Test
    void theDatabaseRejectsAnActiveOnePastItsEnd() {
        var recurring = create(WITH_TAX_ID, JAN_31, JAN_31, 0);
        assertThrows(DataIntegrityViolationException.class,
            () -> jdbc.update("UPDATE recurring_invoices SET next_date = '2027-02-28' WHERE id = ?", recurring.getId()));
    }
}
