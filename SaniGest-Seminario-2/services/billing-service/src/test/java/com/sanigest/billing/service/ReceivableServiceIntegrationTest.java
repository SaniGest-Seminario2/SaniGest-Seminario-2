package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceCommand;
import com.sanigest.billing.dtos.command.RegisterPaymentCommand;
import com.sanigest.billing.dtos.query.CustomerPaymentsQuery;
import com.sanigest.billing.dtos.query.ReceivableQuery;
import com.sanigest.billing.dtos.summary.CustomerBalance;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.filter.ReceivableAging;
import com.sanigest.billing.enums.filter.ReceivableStatusFilter;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.status.PaymentStatus;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.exceptions.ReceivableErrors;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.PaymentRepository;
import com.sanigest.billing.support.Invoices;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.contract.billing.event.CustomerPaymentRegisteredEvent;
import com.sanigest.contract.billing.event.SaleRecordedEvent;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** Collections and accounts receivable on a real PostgreSQL, with the schema of the Flyway migrations. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class ReceivableServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    /** Due on 2027-01-19 (issue + 30): on 2027-01-25 it is 6 days overdue. */
    private static final LocalDate TODAY = LocalDate.parse("2027-01-25");
    private static final BigDecimal TOTAL = new BigDecimal("2624.00");

    @Autowired private InvoiceService invoices;
    @Autowired private ReceivableService service;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        Invoices.insertAccounts(jdbc);
        paymentRepository.deleteAll();
        invoiceRepository.deleteAll();
        jdbc.update("DELETE FROM invoice_sequences");
        jdbc.update("DELETE FROM ncf_sequences");
        NcfRanges.load(jdbc);
        jdbc.update("DELETE FROM payment_sequences");
        jdbc.update("TRUNCATE outbox_events");
    }

    private Invoice create(InvoiceCommand values) {
        return invoices.create(new CreateInvoiceCommand(values, UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);
    }

    private Invoice credit(long companyId) {
        return create(invoice(companyId, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL,
            PaymentCondition.CREDIT));
    }

    private static RegisterPaymentCommand pay(Invoice invoice, long version, String amount, UUID key) {
        return new RegisterPaymentCommand(invoice.getCompanyId(), invoice.getId(), new BigDecimal(amount),
            LocalDate.parse("2027-01-10"), PaymentMethod.TRANSFER, Invoices.account(invoice.getCompanyId()), "TRX-1",
            null, version, key);
    }

    private static ReceivableQuery query(ReceivableStatusFilter status, ReceivableAging aging, boolean includePaid) {
        return new ReceivableQuery(10, 0, 20, null, status, aging, null, null, null, includePaid, null, TODAY);
    }

    @Test
    void partialThenFullPaymentUpdatesBalanceStatusAndVersion() {
        var invoice = credit(10);

        var first = service.register(pay(invoice, invoice.getVersion(), "1000.00", UUID.randomUUID()), ACTOR,
            "Ana Cajera", TODAY, "REC-");
        assertEquals("REC-000001", first.payment().getNumber());
        assertEquals("Ana Cajera", first.payment().getCreatedByName());
        assertEquals(PaymentStatus.PARTIAL, first.invoice().getPaymentStatus());
        assertEquals(new BigDecimal("1624.00"), first.invoice().getBalance());

        var second = service.register(pay(invoice, first.invoice().getVersion(), "1624.00", UUID.randomUUID()),
            ACTOR, "Ana Cajera", TODAY, "REC-");
        assertEquals("REC-000002", second.payment().getNumber());
        assertEquals(PaymentStatus.PAID, second.invoice().getPaymentStatus());
        assertEquals(0, second.invoice().getBalance().signum());

        var detail = service.get(10, invoice.getId(), true, TODAY);
        assertEquals(2, detail.payments().size());
        assertTrue(service.get(10, invoice.getId(), false, TODAY).payments().isEmpty());
    }

    private List<CustomerPaymentRegisteredEvent.Data> publishedPayments() {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE topic = ? ORDER BY payload -> 'data' ->> 'number'",
            String.class, CustomerPaymentRegisteredEvent.DEFAULT_TOPIC).stream()
            .map(json -> JsonMapper.builder().build().readValue(json, CustomerPaymentRegisteredEvent.class).data()).toList();
    }

    /** With half in money and the rest withheld, and with everything withheld. */
    @Test
    void publishesEachCollectionOnceWithWhatWasWithheld() {
        var invoice = credit(10);
        var key = UUID.randomUUID();
        var command = withholding(invoice, invoice.getVersion(), "2394.00", PaymentMethod.TRANSFER, "0", "324.00", key);
        var first = service.register(command, ACTOR, "Ana Cajera", TODAY, "REC-");
        service.register(command, ACTOR, "Ana Cajera", TODAY, "REC-");
        var second = service.register(withholding(invoice, first.invoice().getVersion(), "230.00", null, "230.00", "0",
            UUID.randomUUID()), ACTOR, "Ana Cajera", TODAY, "REC-");

        assertEquals(List.of(
            new CustomerPaymentRegisteredEvent.Data(first.payment().getId(), 10, "REC-000001", invoice.getId(),
                invoice.getNumber(), invoice.getCustomerId(), "2027-01-10", "2394.00", "0.00", "324.00", "2070.00",
                SaleRecordedEvent.PaymentMethod.TRANSFER, Invoices.account(10), ACTOR),
            new CustomerPaymentRegisteredEvent.Data(second.payment().getId(), 10, "REC-000002", invoice.getId(),
                invoice.getNumber(), invoice.getCustomerId(), "2027-01-10", "230.00", "230.00", "0.00", "0.00", null, null,
                ACTOR)), publishedPayments());
        assertEquals(List.of("10", "10"), jdbc.queryForList("SELECT partition_key FROM outbox_events WHERE topic = ?",
            String.class, CustomerPaymentRegisteredEvent.DEFAULT_TOPIC));
    }

    private static RegisterPaymentCommand withholding(Invoice invoice, long version, String amount, PaymentMethod method,
            String isr, String itbis, UUID key) {
        return new RegisterPaymentCommand(10, invoice.getId(), new BigDecimal(amount), LocalDate.parse("2027-01-10"), method,
            method == null ? null : Invoices.account(10), method == null ? null : "TRF-1", null, version, key,
            new BigDecimal(isr), new BigDecimal(itbis));
    }

    /** The customer's "Balance pendiente": only invoices issued on credit, minus their collections. */
    @Test
    void customerBalancesFollowCreditInvoicesAndPayments() {
        var invoice = credit(10);
        create(cash(10, InvoiceStatus.ISSUED));
        create(invoice(10, InvoiceStatus.DRAFT, InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT));
        UUID debtor = invoice.getCustomerId();
        UUID other = UUID.randomUUID();
        service.register(pay(invoice, invoice.getVersion(), "1000.00", UUID.randomUUID()), ACTOR, "Ana", TODAY, "REC-");

        assertEquals(java.util.List.of(new CustomerBalance(other, new BigDecimal("0.00")),
                new CustomerBalance(debtor, new BigDecimal("1624.00"))),
            service.listCustomerBalances(10, java.util.List.of(other, debtor, debtor)));
        assertEquals(0, service.listCustomerBalances(11, java.util.List.of(debtor)).getFirst().outstanding().signum());
    }

    /** From every invoice of the customer, most recent first; nobody else's, neither of the company nor of another one. */
    @Test
    void listsTheCollectionsOfOneCustomerOnly() {
        var older = credit(10);
        var newer = credit(10);
        UUID customer = older.getCustomerId();
        register(older, "100.00", "2027-01-10");
        register(newer, "200.00", "2027-01-12");
        register(older, "300.00", "2027-01-12");
        create(cash(10, InvoiceStatus.ISSUED));
        var someoneElse = credit(10);
        register(someoneElse, "400.00", "2027-01-15");
        jdbc.update("UPDATE invoices SET customer_id = ? WHERE id = ?", UUID.randomUUID(), someoneElse.getId());
        register(credit(11), "500.00", "2027-01-15");

        var all = service.listCustomerPayments(new CustomerPaymentsQuery(10, customer, 0, 20));
        assertEquals(List.of("300.00 " + older.getNumber(), "200.00 " + newer.getNumber(), "100.00 " + older.getNumber()),
            all.items().stream().map(item -> item.payment().getAmount() + " " + item.invoiceNumber()).toList());

        var second = service.listCustomerPayments(new CustomerPaymentsQuery(10, customer, 1, 2));
        assertEquals(List.of(older.getId()), second.items().stream().map(item -> item.payment().getInvoiceId()).toList());
        assertEquals(3, second.totalElements());
        assertEquals(2, second.totalPages());
        assertEquals(1, service.listCustomerPayments(new CustomerPaymentsQuery(11, customer, 0, 20)).totalElements());
        assertEquals(0, service.listCustomerPayments(new CustomerPaymentsQuery(12, customer, 0, 20)).totalElements());
    }

    private void register(Invoice invoice, String amount, String date) {
        long version = service.get(invoice.getCompanyId(), invoice.getId(), false, TODAY).invoice().getVersion();
        service.register(new RegisterPaymentCommand(invoice.getCompanyId(), invoice.getId(), new BigDecimal(amount),
            LocalDate.parse(date), PaymentMethod.TRANSFER, Invoices.account(invoice.getCompanyId()), "TRX-1", null, version,
            UUID.randomUUID()), ACTOR, "Ana", TODAY, "REC-");
    }

    @Test
    void conflictsAndValidations() {
        var invoice = credit(10);

        var stale = assertThrows(ServiceException.class, () -> service.register(
            pay(invoice, invoice.getVersion() + 1, "10.00", UUID.randomUUID()), ACTOR, "Ana", TODAY, "REC-"));
        assertEquals(ErrorCode.ALREADY_EXISTS, stale.getCode());
        assertEquals(ReceivableErrors.VERSION_CONFLICT, stale.getMessage());

        var tooMuch = assertThrows(ServiceException.class, () -> service.register(
            pay(invoice, invoice.getVersion(), "2624.01", UUID.randomUUID()), ACTOR, "Ana", TODAY, "REC-"));
        assertEquals(ErrorCode.INVALID_ARGUMENT, tooMuch.getCode());
        assertTrue(tooMuch.getMessage().contains("overBalanceDue"));

        var paid = service.register(pay(invoice, invoice.getVersion(), "2624.00", UUID.randomUUID()), ACTOR, "Ana",
            TODAY, "REC-");
        var again = assertThrows(ServiceException.class, () -> service.register(
            pay(invoice, paid.invoice().getVersion(), "1.00", UUID.randomUUID()), ACTOR, "Ana", TODAY, "REC-"));
        assertEquals(ReceivableErrors.ALREADY_PAID, again.getMessage());
    }

    @Test
    void theIncomeTaxIsNotWithheldFromTheTipNorOtherTaxes() {
        var values = invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT);
        var invoice = create(taxed(values, null, taxes("10.00", "20.00", "230.00")));
        assertEquals(TOTAL.add(new BigDecimal("260.00")), invoice.getBalance());
        var left = service.get(10, invoice.getId(), true, TODAY).withholdable();
        assertEquals(new BigDecimal("2300.00"), left.isr());
        assertEquals(new BigDecimal("324.00"), left.itbis());
    }

    @Test
    void cashDraftsAndOtherCompaniesAreNotReceivables() {
        var cash = create(cash(10, InvoiceStatus.ISSUED));
        var draft = create(invoice(10, InvoiceStatus.DRAFT, InvoiceReceiptType.CREDITO_FISCAL,
            PaymentCondition.CREDIT));
        var foreign = credit(11);

        for (var invoice : new Invoice[] {cash, draft}) {
            var exception = assertThrows(ServiceException.class, () -> service.get(10, invoice.getId(), true, TODAY));
            assertEquals(ErrorCode.NOT_FOUND, exception.getCode());
        }
        assertThrows(ServiceException.class, () -> service.get(10, foreign.getId(), true, TODAY));
        assertEquals(0, service.list(query(null, null, true), invoice -> invoice).page().totalElements());
    }

    @Test
    void theSameKeyReturnsTheSamePayment() {
        var invoice = credit(10);
        var key = UUID.randomUUID();
        var first = service.register(pay(invoice, invoice.getVersion(), "100.00", key), ACTOR, "Ana", TODAY, "REC-");

        var found = service.findByIdempotencyKey(10, key).orElseThrow();

        assertEquals(first.payment().getId(), found.payment().getId());
        assertTrue(service.findByIdempotencyKey(11, key).isEmpty());
    }

    @Test
    void listsFiltersByStatusAndAgingAndSumsTotals() {
        var overdue = credit(10);
        var paid = credit(10);
        service.register(pay(paid, paid.getVersion(), "2624.00", UUID.randomUUID()), ACTOR, "Ana", TODAY, "REC-");

        var open = service.list(query(null, null, false), invoice -> invoice);
        assertEquals(1, open.page().totalElements());
        assertEquals(overdue.getId(), open.page().items().get(0).getId());
        assertEquals(TOTAL, open.totals().outstanding());
        assertEquals(TOTAL, open.totals().overdue());
        assertEquals(TOTAL, open.totals().d1To30());
        assertEquals(0, open.totals().current().signum());

        assertEquals(2, service.list(query(null, null, true), invoice -> invoice).page().totalElements());
        assertEquals(1, service.list(query(ReceivableStatusFilter.PAID, null, false), invoice -> invoice)
            .page().totalElements());
        assertEquals(1, service.list(query(ReceivableStatusFilter.OVERDUE, null, false), invoice -> invoice)
            .page().totalElements());
        assertEquals(1, service.list(query(null, ReceivableAging.D1_30, false), invoice -> invoice).page()
            .totalElements());
        assertEquals(0, service.list(query(null, ReceivableAging.CURRENT, false), invoice -> invoice).page()
            .totalElements());
    }

    /** One row per customer, each balance in its bucket; no paid ones, cash ones, drafts or other companies. */
    @Test
    void agingByCustomerGroupsOpenBalances() {
        var partial = credit(10);
        service.register(pay(partial, partial.getVersion(), "1000.00", UUID.randomUUID()), ACTOR, "Ana", TODAY, "REC-");
        // Overdue by 30 and 31 days (bucket limit), 91 days, and one due today: the same customer.
        dueOn(credit(10), TODAY.minusDays(30));
        dueOn(credit(10), TODAY.minusDays(31));
        dueOn(credit(10), TODAY.minusDays(91));
        dueOn(credit(10), TODAY);
        // Another customer, with a lower balance and two different names on their invoices.
        UUID other = UUID.randomUUID();
        for (String name : java.util.List.of("Zeta", "Zeta SRL")) {
            jdbc.update("UPDATE invoices SET customer_id = ?, customer_name = ? WHERE id = ?", other, name,
                dueOn(credit(10), TODAY.minusDays(75)));
        }
        var paid = credit(10);
        service.register(pay(paid, paid.getVersion(), "2624.00", UUID.randomUUID()), ACTOR, "Ana", TODAY, "REC-");
        create(cash(10, InvoiceStatus.ISSUED));
        create(invoice(10, InvoiceStatus.DRAFT, InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT));
        credit(11);

        var result = service.byCustomer(query(null, null, false));

        assertEquals(TODAY, result.asOf());
        assertEquals(2, result.page().totalElements());
        var first = result.page().items().get(0);
        assertEquals(partial.getCustomerId(), first.customerId());
        assertEquals(new BigDecimal("12120.00"), first.balances().outstanding());
        assertEquals(TOTAL, first.balances().current());
        assertEquals(new BigDecimal("4248.00"), first.balances().d1To30());
        assertEquals(TOTAL, first.balances().d31To60());
        assertEquals(new BigDecimal("0.00"), first.balances().d61To90());
        assertEquals(TOTAL, first.balances().d90Plus());
        assertEquals(new BigDecimal("9496.00"), first.balances().overdue());
        var second = result.page().items().get(1);
        assertEquals(other, second.customerId());
        assertEquals(new BigDecimal("5248.00"), second.balances().d61To90());

        // The total is of all the customers, on the second page too.
        var page = service.byCustomer(new ReceivableQuery(10, 1, 1, null, null, null, null, null, null, false, null,
            TODAY));
        assertEquals(java.util.List.of(other),
            page.page().items().stream().map(customerAging -> customerAging.customerId()).toList());
        assertEquals(2, page.page().totalPages());
        assertEquals(new BigDecimal("17368.00"), page.totals().outstanding());
    }

    private UUID dueOn(Invoice invoice, LocalDate dueDate) {
        jdbc.update("UPDATE invoices SET issue_date = ?, due_date = ? WHERE id = ?", dueDate.minusDays(30), dueDate,
            invoice.getId());
        return invoice.getId();
    }
}
