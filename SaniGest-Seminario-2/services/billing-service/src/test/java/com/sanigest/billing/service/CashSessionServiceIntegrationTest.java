package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.CloseSessionCommand;
import com.sanigest.billing.dtos.CreateInvoiceCommand;
import com.sanigest.billing.dtos.OpenSessionCommand;
import com.sanigest.billing.dtos.RegisterCollectionCommand;
import com.sanigest.billing.entity.CashSession;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.CashSessionStatus;
import com.sanigest.billing.enums.InvoiceReceiptType;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.PaymentCondition;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.billing.enums.PaymentStatus;
import com.sanigest.billing.repository.CashCollectionRepository;
import com.sanigest.billing.repository.CashSessionRepository;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.PaymentRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.billing.support.Invoices;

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

/** Turnos de caja, cobros y arqueo en PostgreSQL real, con db/cash.sql. */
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
    @Autowired private CashSessionRepository sessionRepository;
    @Autowired private CashCollectionRepository collectionRepository;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private JdbcTemplate jdbc;

    /** Antes y después: las FK de caja a invoices e invoice_payments bloquearían la limpieza de las otras pruebas. */
    @BeforeEach
    @AfterEach
    void clean() {
        Invoices.insertAccounts(jdbc);
        collectionRepository.deleteAll();
        sessionRepository.deleteAll();
        paymentRepository.deleteAll();
        invoiceRepository.deleteAll();
        jdbc.update("DELETE FROM cash_sequences");
        jdbc.update("DELETE FROM invoice_sequences");
        jdbc.update("DELETE FROM ncf_sequences");
        jdbc.update("DELETE FROM payment_sequences");
    }

    private Invoice credit() {
        return invoices.create(new CreateInvoiceCommand(invoice(10, InvoiceStatus.ISSUED,
            InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT), UUID.randomUUID()), WITH_TAX_ID, ITEMS,
            CASHIER);
    }

    private CashSession open(UUID cashier, String openingFloat) {
        return service.open(new OpenSessionCommand(10, new BigDecimal(openingFloat), UUID.randomUUID()), cashier,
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
        assertEquals(session.getId(), service.current(10, CASHIER).getId());

        var invoice = credit();
        var result = service.collect(collect(session, invoice, List.of(
            tender(PaymentMethod.CARD, "1000.00"), tender(PaymentMethod.CASH, "2000.00"))), CASHIER, "Ana", TODAY);

        assertEquals("RCJ-000001", result.collection().getNumber());
        assertEquals(new BigDecimal("2624.00"), result.collection().getApplied());
        assertEquals(new BigDecimal("376.00"), result.collection().getChange());
        assertEquals(PaymentStatus.PAID, result.invoice().getPaymentStatus());
        assertEquals(2, paymentRepository.count());
        var after = result.session();
        assertEquals(new BigDecimal("2000.00"), after.getCashReceived());
        assertEquals(new BigDecimal("376.00"), after.getCashChange());
        assertEquals(new BigDecimal("2124.00"), after.expectedCash());

        var closed = service.close(new CloseSessionCommand(10, session.getId(), new BigDecimal("2124.00"), null,
            after.getVersion(), UUID.randomUUID()), CASHIER, "Ana");
        assertEquals(CashSessionStatus.CLOSED, closed.getStatus());
        assertEquals(0, closed.getDifference().signum());
        assertEquals(1, service.get(10, session.getId(), CASHIER).collections().size());
        var none = assertThrows(ServiceException.class, () -> service.current(10, CASHIER));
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
            List.of(tender(PaymentMethod.CASH, "1.00"))), OTHER, "Otro", TODAY));
    }

    @Test
    void conflictsAndValidations() {
        var session = open(CASHIER, "0.00");
        var invoice = credit();

        var excess = assertThrows(ServiceException.class, () -> service.collect(collect(session, invoice,
            List.of(tender(PaymentMethod.CARD, "3000.00"))), CASHIER, "Ana", TODAY));
        assertEquals(ErrorCode.INVALID_ARGUMENT, excess.getCode());

        var stale = new RegisterCollectionCommand(10, session.getId(), invoice.getId(), invoice.getVersion(),
            List.of(tender(PaymentMethod.CASH, "1.00")), null, session.getVersion() + 1, UUID.randomUUID());
        assertEquals(ErrorCode.ALREADY_EXISTS,
            assertThrows(ServiceException.class, () -> service.collect(stale, CASHIER, "Ana", TODAY)).getCode());

        var notes = assertThrows(ServiceException.class, () -> service.close(new CloseSessionCommand(10,
            session.getId(), new BigDecimal("5.00"), null, session.getVersion(), UUID.randomUUID()), CASHIER, "Ana"));
        assertEquals(ErrorCode.INVALID_ARGUMENT, notes.getCode());
        assertTrue(notes.getMessage().startsWith("notes:"));

        var closed = service.close(new CloseSessionCommand(10, session.getId(), new BigDecimal("5.00"), "Sobrante",
            session.getVersion(), UUID.randomUUID()), CASHIER, "Ana");
        assertEquals(new BigDecimal("5.00"), closed.getDifference());
        var late = assertThrows(ServiceException.class, () -> service.collect(collect(closed, invoice,
            List.of(tender(PaymentMethod.CASH, "1.00"))), CASHIER, "Ana", TODAY));
        assertEquals(ErrorCode.ALREADY_EXISTS, late.getCode());
    }

    @Test
    void theSameKeyReplaysTheCollection() {
        var session = open(CASHIER, "0.00");
        var command = collect(session, credit(), List.of(tender(PaymentMethod.CASH, "100.00")));

        var first = service.collect(command, CASHIER, "Ana", TODAY);
        var again = service.collect(command, CASHIER, "Ana", TODAY);

        assertEquals(first.collection().getId(), again.collection().getId());
        assertEquals(1, paymentRepository.count());
        assertTrue(service.findCollectionWith(10, command.idempotencyKey()).isPresent());
        assertTrue(service.findCollectionWith(11, command.idempotencyKey()).isEmpty());
    }
}
