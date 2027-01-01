package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.CashPayment;
import com.sanigest.billing.dtos.command.CloseSessionCommand;
import com.sanigest.billing.dtos.command.CreateCreditNoteCommand;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.ExtendSessionCommand;
import com.sanigest.billing.dtos.command.OpenSessionCommand;
import com.sanigest.billing.dtos.command.RegisterCollectionCommand;
import com.sanigest.billing.dtos.command.UpdateInvoiceCommand;
import com.sanigest.billing.dtos.integration.InvoiceIssuer;
import com.sanigest.billing.entity.CashSession;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.status.CashSessionStatus;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.status.PaymentStatus;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.exceptions.CashSessionErrors;
import com.sanigest.billing.policy.CashPolicy;
import com.sanigest.billing.repository.CashCollectionRepository;
import com.sanigest.billing.repository.CashSessionRepository;
import com.sanigest.billing.repository.CreditNoteRepository;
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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** Cash register shifts, collections and count on a real PostgreSQL, with the schema of the Flyway migrations. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class CashSessionServiceIntegrationTest {

    private static final UUID CASHIER = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID OTHER = UUID.fromString("2a1f7d0e-6c55-4c1b-9d0b-5c4f0f8d1e11");
    private static final LocalDate TODAY = LocalDate.parse("2027-01-25");

    @Autowired private InvoiceService invoices;
    @Autowired private CashSessionService service;
    @Autowired private ReceivableService receivables;
    @Autowired private CashSessionRepository sessionRepository;
    @Autowired private CashCollectionRepository collectionRepository;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private CreditNoteService creditNotes;
    @Autowired private CreditNoteRepository creditNoteRepository;
    @Autowired private JdbcTemplate jdbc;

    /** Before and after: the register's FKs to invoices and invoice_payments would block the other tests' cleanup. */
    @BeforeEach
    @AfterEach
    void clean() {
        Invoices.insertAccounts(jdbc);
        collectionRepository.deleteAll();
        sessionRepository.deleteAll();
        creditNoteRepository.deleteAll();
        paymentRepository.deleteAll();
        invoiceRepository.deleteAll();
        jdbc.update("DELETE FROM cash_sequences");
        jdbc.update("DELETE FROM invoice_sequences");
        jdbc.update("DELETE FROM ncf_sequences");
        NcfRanges.load(jdbc);
        jdbc.update("DELETE FROM payment_sequences");
        jdbc.update("DELETE FROM credit_note_sequences");
        jdbc.update("TRUNCATE outbox_events");
    }

    private List<CustomerPaymentRegisteredEvent.Data> publishedPayments() {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE topic = ? ORDER BY payload -> 'data' ->> 'number'",
            String.class, CustomerPaymentRegisteredEvent.DEFAULT_TOPIC).stream()
            .map(json -> JsonMapper.builder().build().readValue(json, CustomerPaymentRegisteredEvent.class).data()).toList();
    }

    private Invoice credit() {
        return invoices.create(new CreateInvoiceCommand(invoice(10, InvoiceStatus.ISSUED,
            InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT), UUID.randomUUID()), WITH_TAX_ID, ITEMS,
            CASHIER);
    }

    private CashSession open(UUID cashier, String openingFloat) {
        return service.open(new OpenSessionCommand(10, new BigDecimal(openingFloat), 8, UUID.randomUUID()), cashier,
            "Ana Cajera");
    }

    private static RegisterCollectionCommand collect(CashSession session, Invoice invoice,
            List<RegisterCollectionCommand.Tender> tenders) {
        return new RegisterCollectionCommand(10, session.getId(), invoice.getId(), invoice.getVersion(), tenders,
            null, session.getVersion(), UUID.randomUUID());
    }

    private static RegisterCollectionCommand.Tender tender(PaymentMethod method, String amount) {
        return new RegisterCollectionCommand.Tender(method, Invoices.account(10), new BigDecimal(amount), null);
    }

    @Test
    void collectsWithChangeAndClosesEven() {
        var session = open(CASHIER, "500.00");
        assertEquals("CAJ-000001", session.getNumber());
        assertEquals(session.getId(), service.findCurrentSession(10, CASHIER).getId());

        var invoice = credit();
        var result = service.collect(collect(session, invoice, List.of(
            tender(PaymentMethod.CARD, "1000.00"), tender(PaymentMethod.CASH, "2000.00"))), CASHIER, "Ana", TODAY, "REC-");

        assertEquals("RCJ-000001", result.collection().getNumber());
        assertEquals(new BigDecimal("2624.00"), result.collection().getApplied());
        assertEquals(new BigDecimal("376.00"), result.collection().getChange());
        assertEquals(PaymentStatus.PAID, result.invoice().getPaymentStatus());
        assertEquals(2, paymentRepository.count());
        // One event for each method, without the change that was given back.
        assertEquals(List.of("CARD 1000.00", "CASH 1624.00"), publishedPayments().stream()
            .map(payment -> payment.method() + " " + payment.received()).toList());
        var after = result.session();
        assertEquals(new BigDecimal("2000.00"), after.getCashReceived());
        assertEquals(new BigDecimal("376.00"), after.getCashChange());
        assertEquals(new BigDecimal("2124.00"), after.expectedCash());

        var closed = service.close(new CloseSessionCommand(10, session.getId(), new BigDecimal("2124.00"), null,
            after.getVersion(), UUID.randomUUID()), CASHIER, "Ana", false);
        assertEquals(CashSessionStatus.CLOSED, closed.getStatus());
        assertEquals(0, closed.getDifference().signum());
        assertEquals(1, service.get(10, session.getId(), CASHIER).collections().size());
        var none = assertThrows(ServiceException.class, () -> service.findCurrentSession(10, CASHIER));
        assertEquals(ErrorCode.NOT_FOUND, none.getCode());
    }

    @Test
    void oneOpenSessionPerCashierAndNoForeignAccess() {
        var session = open(CASHIER, "0.00");
        var twice = assertThrows(ServiceException.class, () -> open(CASHIER, "0.00"));
        assertEquals(ErrorCode.ALREADY_EXISTS, twice.getCode());

        var foreign = assertThrows(ServiceException.class, () -> service.get(10, session.getId(), OTHER));
        assertEquals(ErrorCode.NOT_FOUND, foreign.getCode());
        assertNotNull(service.get(10, session.getId(), null));
        assertThrows(ServiceException.class, () -> service.collect(collect(session, credit(),
            List.of(tender(PaymentMethod.CASH, "1.00"))), OTHER, "Otro", TODAY, "REC-"));
    }

    @Test
    void conflictsAndValidations() {
        var session = open(CASHIER, "0.00");
        var invoice = credit();

        var excess = assertThrows(ServiceException.class, () -> service.collect(collect(session, invoice,
            List.of(tender(PaymentMethod.CARD, "3000.00"))), CASHIER, "Ana", TODAY, "REC-"));
        assertEquals(ErrorCode.INVALID_ARGUMENT, excess.getCode());

        var stale = new RegisterCollectionCommand(10, session.getId(), invoice.getId(), invoice.getVersion(),
            List.of(tender(PaymentMethod.CASH, "1.00")), null, session.getVersion() + 1, UUID.randomUUID());
        assertEquals(ErrorCode.ALREADY_EXISTS,
            assertThrows(ServiceException.class, () -> service.collect(stale, CASHIER, "Ana", TODAY, "REC-")).getCode());

        var notes = assertThrows(ServiceException.class, () -> service.close(new CloseSessionCommand(10,
            session.getId(), new BigDecimal("5.00"), null, session.getVersion(), UUID.randomUUID()), CASHIER, "Ana", false));
        assertEquals(ErrorCode.INVALID_ARGUMENT, notes.getCode());
        assertTrue(notes.getMessage().startsWith("notes:"));

        var closed = service.close(new CloseSessionCommand(10, session.getId(), new BigDecimal("5.00"), "Sobrante",
            session.getVersion(), UUID.randomUUID()), CASHIER, "Ana", false);
        assertEquals(new BigDecimal("5.00"), closed.getDifference());
        var late = assertThrows(ServiceException.class, () -> service.collect(collect(closed, invoice,
            List.of(tender(PaymentMethod.CASH, "1.00"))), CASHIER, "Ana", TODAY, "REC-"));
        assertEquals(ErrorCode.ALREADY_EXISTS, late.getCode());
    }

    /** As if time had passed: the shift expired a minute ago. */
    private CashSession expire(CashSession session) {
        jdbc.update("UPDATE cash_sessions SET opened_at = now() - interval '9 hours', "
            + "expires_at = now() - interval '1 minute' WHERE id = ?", session.getId());
        return sessionRepository.findById(session.getId()).orElseThrow();
    }

    private static CloseSessionCommand count(CashSession session, String counted) {
        return new CloseSessionCommand(10, session.getId(), new BigDecimal(counted), null, session.getVersion(),
            UUID.randomUUID());
    }

    private static void assertConflict(String message, org.junit.jupiter.api.function.Executable action) {
        var error = assertThrows(ServiceException.class, action);
        assertEquals(ErrorCode.ALREADY_EXISTS, error.getCode());
        assertEquals(message, error.getMessage());
    }

    @Test
    void anExpiredSessionOnlyAcceptsTheCount() {
        var fresh = open(CASHIER, "100.00");
        assertEquals(java.time.Duration.ofHours(8), java.time.Duration.between(fresh.getOpenedAt(), fresh.getExpiresAt()));
        assertFalse(fresh.isExpired(java.time.Instant.now()));
        var command = collect(fresh, credit(), List.of(tender(PaymentMethod.CASH, "50.00")));
        service.collect(command, CASHIER, "Ana", TODAY, "REC-");

        var session = expire(fresh);
        assertTrue(session.isExpired(java.time.Instant.now()));
        // Repeating a collection already made still returns that collection; a new one does not go in.
        assertEquals(new BigDecimal("50.00"), service.collect(command, CASHIER, "Ana", TODAY, "REC-").collection().getApplied());
        assertConflict(CashSessionErrors.SESSION_EXPIRED, () -> service.collect(collect(session, credit(),
            List.of(tender(PaymentMethod.CASH, "1.00"))), CASHIER, "Ana", TODAY, "REC-"));
        assertConflict(CashSessionErrors.SESSION_EXPIRED,
            () -> service.extend(new ExtendSessionCommand(10, session.getId(), 1, session.getVersion()), CASHIER));
        // It is still their current shift: they cannot open another one without the count.
        assertEquals(session.getId(), service.findCurrentSession(10, CASHIER).getId());
        assertConflict(CashSessionErrors.ALREADY_OPEN, () -> open(CASHIER, "0.00"));

        var closed = service.close(count(session, "150.00"), CASHIER, "Ana", false);
        assertFalse(closed.isExpired(java.time.Instant.now()));
        assertNotNull(open(CASHIER, "0.00"));
    }

    @Test
    void extendsOnceAndNeverBeyondTheMaximum() {
        var session = open(CASHIER, "0.00");
        var command = new ExtendSessionCommand(10, session.getId(), 2, session.getVersion());
        var extended = service.extend(command, CASHIER);
        assertEquals(session.getExpiresAt().plus(java.time.Duration.ofHours(2)), extended.getExpiresAt());
        assertConflict(CashSessionErrors.SESSION_CHANGED, () -> service.extend(command, CASHIER));
        var tooLong = assertThrows(ServiceException.class, () -> service.extend(
            new ExtendSessionCommand(10, session.getId(), 3, extended.getVersion()), CASHIER));
        assertEquals("hours: " + CashPolicy.EXTENSION_TOO_LONG, tooLong.getMessage());
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(ServiceException.class, () -> service.extend(
            new ExtendSessionCommand(10, session.getId(), 1, extended.getVersion()), OTHER)).getCode());
    }

    @Test
    void anotherUserClosesItOnlyWhenAllowedAndNoLongerInUse() {
        var session = open(CASHIER, "0.00");
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(ServiceException.class,
            () -> service.close(count(session, "0.00"), OTHER, "Otro", false)).getCode());
        assertConflict(CashSessionErrors.STILL_IN_USE, () -> service.close(count(session, "0.00"), OTHER, "Otro", true));

        var closed = service.close(count(expire(session), "0.00"), OTHER, "Dueña", true);
        assertEquals(OTHER, closed.getClosedBy());
        assertEquals("Dueña", closed.getClosedByName());
        assertEquals("Ana Cajera", closed.getCashierName());
    }

    @Test
    void sessionsOpenedBeforeAskingTheDurationNeverExpire() {
        var id = open(CASHIER, "0.00").getId();
        jdbc.update("UPDATE cash_sessions SET opened_at = now() - interval '3 days', expires_at = NULL WHERE id = ?", id);
        var session = sessionRepository.findById(id).orElseThrow();
        assertFalse(session.isExpired(java.time.Instant.now()));
        assertConflict(CashSessionErrors.NOT_EXTENDABLE,
            () -> service.extend(new ExtendSessionCommand(10, id, 1, session.getVersion()), CASHIER));
        var result = service.collect(collect(session, credit(), List.of(tender(PaymentMethod.CASH, "10.00"))), CASHIER,
            "Ana", TODAY, "REC-");
        assertNotNull(service.close(count(result.session(), "10.00"), OTHER, "Dueña", true).getClosedAt());
    }

    @Test
    void theSameKeyReplaysTheCollection() {
        var session = open(CASHIER, "0.00");
        var command = collect(session, credit(), List.of(tender(PaymentMethod.CASH, "100.00")));

        var first = service.collect(command, CASHIER, "Ana", TODAY, "REC-");
        var again = service.collect(command, CASHIER, "Ana", TODAY, "REC-");

        assertEquals(first.collection().getId(), again.collection().getId());
        assertEquals(1, paymentRepository.count());
        assertTrue(service.findCollectionWith(10, command.idempotencyKey()).isPresent());
        assertTrue(service.findCollectionWith(11, command.idempotencyKey()).isEmpty());
    }

    /** As if they had opened it on the day of the test invoices. */
    private CashSession openOnIssueDate(String openingFloat) {
        var id = open(CASHIER, openingFloat).getId();
        jdbc.update("UPDATE cash_sessions SET opened_at = '2026-12-20T12:00:00Z', expires_at = '2026-12-20T20:00:00Z' WHERE id = ?", id);
        return sessionRepository.findById(id).orElseThrow();
    }

    private Invoice cashSale(UUID seller) {
        return invoices.create(new CreateInvoiceCommand(Invoices.cash(10, InvoiceStatus.ISSUED), UUID.randomUUID()),
            WITH_TAX_ID, ITEMS, seller);
    }

    private BigDecimal expected(CashSession session) {
        return sessionRepository.findById(session.getId()).orElseThrow().expectedCash();
    }

    @Test
    void cashSalesOfTheCashierCountInTheSession() {
        var session = openOnIssueDate("500.00");
        var direct = cashSale(CASHIER);
        var draft = invoices.create(new CreateInvoiceCommand(Invoices.cash(10, InvoiceStatus.DRAFT), UUID.randomUUID()),
            WITH_TAX_ID, ITEMS, OTHER);
        assertEquals(new BigDecimal("3124.00"), expected(session));
        invoices.update(new UpdateInvoiceCommand(draft.getId(), draft.getVersion(), Invoices.cash(10, InvoiceStatus.ISSUED)),
            WITH_TAX_ID, ITEMS, CASHIER);

        // Neither another user's without a shift, nor a credit one, nor one paid by card.
        cashSale(OTHER);
        credit();
        invoices.create(new CreateInvoiceCommand(paidWith(PaymentMethod.CARD), UUID.randomUUID()), WITH_TAX_ID, ITEMS, CASHIER);

        assertEquals(new BigDecimal("5748.00"), expected(session));
        var detail = service.get(10, session.getId(), CASHIER);
        assertEquals(List.of(draft.getId(), direct.getId()), detail.sales().stream().map(Invoice::getId).toList());
        assertEquals(new BigDecimal("5248.00"), detail.session().getCashSales());
        assertEquals(0, detail.session().getCollectionsCount());
        assertConflict(CashSessionErrors.SESSION_CHANGED, () -> service.close(count(session, "500.00"), CASHIER, "Ana", false));
        assertEquals(0, service.close(count(detail.session(), "5748.00"), CASHIER, "Ana", false).getDifference().signum());

        assertNull(cashSale(CASHIER).getCashSessionId());
    }

    private com.sanigest.billing.entity.Payment receive(Invoice invoice, PaymentMethod method, String date, String isrWithheld,
            UUID key, UUID actor) {
        return receivables.register(new com.sanigest.billing.dtos.command.RegisterPaymentCommand(10, invoice.getId(),
            new BigDecimal("1000.00"), LocalDate.parse(date), method, Invoices.account(10), "TRX-1", null,
            invoice.getVersion(), key, new BigDecimal(isrWithheld), null), actor, "Ana", TODAY, "REC-").payment();
    }

    /** The same money counts the same in the count whether it is collected from the register or from Cuentas por cobrar. */
    @Test
    void cashReceivedFromReceivablesCountsInTheSession() {
        var session = openOnIssueDate("500.00");
        var key = UUID.randomUUID();
        var invoice = credit();
        var payment = receive(invoice, PaymentMethod.CASH, "2027-01-25", "100.00", key, CASHIER);
        // Repeating the request does not add it twice.
        assertEquals(payment.getId(), receive(invoice, PaymentMethod.CASH, "2027-01-25", "100.00", key, CASHIER).getId());

        // 900 came in: the customer withheld the other 100.
        assertEquals(new BigDecimal("1400.00"), expected(session));
        var collection = service.get(10, session.getId(), CASHIER).collections().getFirst();
        assertEquals(new BigDecimal("900.00"), collection.getApplied());
        assertEquals(payment.getId(), collection.getTenders().getFirst().getPaymentId());

        // Neither by transfer, nor from someone without a shift, nor a collection from before the opening.
        receive(credit(), PaymentMethod.TRANSFER, "2027-01-25", "0.00", UUID.randomUUID(), CASHIER);
        receive(credit(), PaymentMethod.CASH, "2027-01-25", "0.00", UUID.randomUUID(), OTHER);
        jdbc.update("UPDATE cash_sessions SET opened_at = '2027-01-25T12:00:00Z', expires_at = '2027-01-25T20:00:00Z'");
        receive(credit(), PaymentMethod.CASH, "2027-01-24", "0.00", UUID.randomUUID(), CASHIER);
        assertEquals(new BigDecimal("1400.00"), expected(session));
    }

    private static com.sanigest.billing.dtos.command.InvoiceCommand paidWith(PaymentMethod method) {
        var command = Invoices.cash(10, InvoiceStatus.ISSUED);
        return new com.sanigest.billing.dtos.command.InvoiceCommand(command.companyId(), command.customerId(),
            command.receiptType(),
            command.paymentCondition(), command.issueDate(), command.dueDate(), command.notes(), command.status(),
            command.lines(),
            new CashPayment(method, Invoices.account(10), null), command.incomeType(), command.taxes(), null);
    }

    @Test
    void aSaleDatedBeforeTheOpeningIsNotInTheDrawer() {
        var session = openOnIssueDate("500.00");
        jdbc.update("UPDATE cash_sessions SET opened_at = '2026-12-21T12:00:00Z', expires_at = '2026-12-21T20:00:00Z'");
        assertNull(cashSale(CASHIER).getCashSessionId());
        assertEquals(new BigDecimal("500.00"), expected(session));
    }

    @Test
    void aCashRefundLeavesTheSession() {
        var session = openOnIssueDate("500.00");
        var sale = cashSale(CASHIER);
        var note = creditNotes.create(new CreateCreditNoteCommand(10, sale.getId(), sale.getVersion(), "Devolución", true,
            List.of(new CreateCreditNoteCommand.Line(0, BigDecimal.ONE)), Invoices.paid(10), UUID.randomUUID()),
            new InvoiceIssuer("Ferretería Central", "131000009", false), CASHIER, "Ana", ISSUE_DATE);

        assertEquals(new BigDecimal("1062.00"), note.getRefunded());
        assertEquals(new BigDecimal("2062.00"), expected(session));
        assertEquals(note.getId(), service.get(10, session.getId(), CASHIER).refunds().getFirst().getId());
    }
}
