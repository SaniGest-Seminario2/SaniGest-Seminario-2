package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.OpeningReceivable;
import com.sanigest.billing.dtos.command.RegisterPaymentCommand;
import com.sanigest.billing.dtos.query.InvoiceQuery;
import com.sanigest.billing.dtos.query.ReceivableQuery;
import com.sanigest.billing.dtos.query.SaleQuery;
import com.sanigest.billing.dtos.result.ImportResult;
import com.sanigest.billing.dtos.summary.CustomerBalance;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.status.PaymentStatus;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.PaymentRepository;
import com.sanigest.billing.support.Invoices;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Opening balances on a real PostgreSQL: they are collected like a credit invoice, but they are not sales. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class OpeningReceivableIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate TODAY = LocalDate.parse("2027-01-25");

    @Autowired private OpeningReceivableService service;
    @Autowired private ReceivableService receivables;
    @Autowired private InvoiceService invoices;
    @Autowired private SaleService sales;
    @Autowired private CreditNoteService notes;
    @Autowired private SalesTaxReportService reports;
    @Autowired private InvoiceRepository repository;
    @Autowired private PaymentRepository payments;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void clean() {
        Invoices.insertAccounts(jdbc);
        payments.deleteAll();
        repository.deleteAll();
        for (var table : List.of("invoice_sequences", "ncf_sequences", "payment_sequences", "invoice_usage", "outbox_events")) {
            jdbc.update("DELETE FROM " + table);
        }
        NcfRanges.load(jdbc);
    }

    private static OpeningReceivable row(String number, String balance, String itbis) {
        return new OpeningReceivable("131000001", null, number, LocalDate.parse("2026-11-10"), LocalDate.parse("2026-12-10"),
            new BigDecimal(balance), new BigDecimal(itbis));
    }

    private ImportResult load(long companyId, boolean validateOnly, OpeningReceivable... rows) {
        return service.importAll(companyId, List.of(rows), Collections.nCopies(rows.length, WITH_TAX_ID), ACTOR, validateOnly);
    }

    private Invoice opening(String number) {
        load(10, false, row(number, "1180.00", "180.00"));
        return repository.findAll().stream().filter(invoice -> invoice.getNumber().equals(number)).findFirst()
            .orElseThrow();
    }

    private RegisterPaymentCommand pay(Invoice invoice, String amount, String isr, String itbis) {
        return new RegisterPaymentCommand(10, invoice.getId(), new BigDecimal(amount), LocalDate.parse("2027-01-10"),
            PaymentMethod.TRANSFER, account(10), "TRX-1", null, repository.findById(invoice.getId()).orElseThrow().getVersion(),
            UUID.randomUUID(), new BigDecimal(isr), new BigDecimal(itbis));
    }

    private static ErrorCode code(Runnable call) {
        return assertThrows(ServiceException.class, call::run).getCode();
    }

    @Test
    void repeatingTheImportNeverDuplicates() {
        assertEquals(new ImportResult(2, List.of(1)), load(10, true, row("A-1", "100", "0"), row("a-1", "100", "0"),
            row("A-2", "50", "0")));
        assertEquals(0, repository.count());

        assertEquals(1, load(10, false, row("A-1", "100", "0")).newCount());
        assertEquals(new ImportResult(1, List.of(0)), load(10, false, row("a-1", "999", "0"), row("A-2", "50", "0")));
        assertEquals(2, repository.count());
        // Another customer can have the same number; another company, too.
        var other = new com.sanigest.billing.dtos.integration.InvoiceCustomer(UUID.randomUUID(), "Otro", null, true);
        assertEquals(1, service.importAll(10, List.of(row("A-1", "5", "0")), List.of(other), ACTOR, false).newCount());
        assertEquals(1, load(11, false, row("A-1", "100", "0")).newCount());
    }

    @Test
    void simultaneousImportsDoNotDuplicate() throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<ImportResult> task = () -> load(10, false, row("A-1", "100", "0"), row("A-2", "50", "0"));
            var results = pool.invokeAll(List.of(task, task));
            assertEquals(2, results.get(0).get().newCount() + results.get(1).get().newCount());
        }
        assertEquals(2, repository.count());
    }

    /** The previous system's number may match the one SaniGest will give its first invoice. */
    @Test
    void itsNumberDoesNotCollideWithTheOwnNumbering() {
        opening("FAC-000001");
        var own = invoices.create(new CreateInvoiceCommand(invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL,
            PaymentCondition.CREDIT), UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);
        assertEquals("FAC-000001", own.getNumber());
    }

    @Test
    void isCollectedLikeACreditInvoice() {
        var opening = opening("A-1");

        var list = receivables.list(new ReceivableQuery(10, 0, 20, "a-1", null, null, null, null, null, false, null,
            TODAY), invoice -> invoice);
        assertEquals(new BigDecimal("1180.00"), list.totals().overdue());
        assertTrue(list.page().items().getFirst().isOpeningBalance());
        assertEquals(new BigDecimal("1180.00"), receivables.byCustomer(new ReceivableQuery(10, 0, 20, null, null, null, null, null,
            null, false, null, TODAY)).totals().d31To60());
        assertEquals(List.of(new CustomerBalance(CUSTOMER, new BigDecimal("1180.00"))),
            receivables.listCustomerBalances(10, List.of(CUSTOMER)));

        var partial = receivables.register(pay(opening, "180.00", "0", "0"), ACTOR, "Ana", TODAY, "REC-");
        assertEquals(PaymentStatus.PARTIAL, partial.invoice().getPaymentStatus());
        assertEquals(PaymentStatus.PAID, receivables.register(pay(opening, "1000.00", "0", "0"), ACTOR, "Ana", TODAY, "REC-")
            .invoice().getPaymentStatus());
        assertEquals(2, receivables.get(10, opening.getId(), true, TODAY).payments().size());
    }

    @Test
    void isNeitherAnInvoiceNorASale() {
        var opening = opening("A-1");
        // The customer withholds the ITBIS when paying: there is no invoice to resend in the 607, but it is a credit for the
        // company.
        receivables.register(pay(opening, "1180.00", "0", "54.00"), ACTOR, "Ana", TODAY, "REC-");

        assertEquals(0, invoices.list(new InvoiceQuery(10, 0, 20, "", null, null, null, null, null), true,
            invoice -> invoice).page().totalElements());
        assertEquals(0, sales.list(new SaleQuery(10, 0, 20, "", null, null, null, null, null, null), invoice -> invoice)
            .page().totalElements());
        assertEquals(ErrorCode.NOT_FOUND, code(() -> invoices.get(10, opening.getId())));
        assertEquals(ErrorCode.NOT_FOUND, code(() -> sales.get(10, opening.getId(), invoice -> invoice)));
        assertEquals(ErrorCode.NOT_FOUND, code(() -> notes.list(10, opening.getId())));
        assertTrue(reports.buildSalesReport(10, YearMonth.parse("2026-11"), "401007551").rows().isEmpty());
        var january = reports.buildSalesReport(10, YearMonth.parse("2027-01"), "401007551");
        assertTrue(january.rows().isEmpty());
        assertEquals(0, new BigDecimal("54").compareTo(january.withheld().itbis()));
        assertEquals(0, invoices.issuedThisMonth(10));
        assertEquals(0, jdbc.queryForObject("SELECT sum(last_value) FROM ncf_sequences", Integer.class));
    }

    @Test
    void onlyAnOpeningBalanceWithoutPaymentsIsDeleted() {
        var opening = opening("A-1");
        var paid = opening("A-2");
        receivables.register(pay(paid, "1.00", "0", "0"), ACTOR, "Ana", TODAY, "REC-");
        var normal = invoices.create(new CreateInvoiceCommand(invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL,
            PaymentCondition.CREDIT), UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);

        assertEquals(ErrorCode.NOT_FOUND, code(() -> service.delete(11, opening.getId(), ACTOR)));
        assertEquals(ErrorCode.NOT_FOUND, code(() -> service.delete(10, normal.getId(), ACTOR)));
        assertEquals(ErrorCode.ALREADY_EXISTS, code(() -> service.delete(10, paid.getId(), ACTOR)));
        service.delete(10, opening.getId(), ACTOR);
        assertEquals(2, repository.count());
        assertEquals(1, load(10, false, row("A-1", "100", "0")).newCount());
    }
}
