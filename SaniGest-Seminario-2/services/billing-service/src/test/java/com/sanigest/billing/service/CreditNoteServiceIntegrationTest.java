package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.CashPayment;
import com.sanigest.billing.dtos.command.CreateCreditNoteCommand;
import com.sanigest.billing.dtos.command.CreateCreditNoteCommand.Line;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.dtos.command.RegisterPaymentCommand;
import com.sanigest.billing.dtos.integration.InvoiceIssuer;
import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.entity.embeddable.SaleTaxes;
import com.sanigest.billing.enums.category.MovementOrigin;
import com.sanigest.billing.enums.status.ElectronicStatus;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.status.PaymentStatus;
import com.sanigest.billing.enums.status.SimulatedResult;
import com.sanigest.billing.enums.type.IncomeType;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.MovementType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.exceptions.CreditNoteErrors;
import com.sanigest.billing.repository.ElectronicSimulationRepository;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.sequence.NcfSequence;
import com.sanigest.billing.support.Invoices;
import com.sanigest.billing.worker.ElectronicInvoiceSender;
import com.sanigest.contract.billing.event.SaleCreditedEvent;
import com.sanigest.contract.billing.event.SaleRecordedEvent;
import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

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

/** Credit notes with a real PostgreSQL: amounts, balance, refund, stock, sale and submission to the DGII. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class CreditNoteServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate TODAY = LocalDate.parse("2026-12-25");
    private static final InvoiceIssuer TRADITIONAL = new InvoiceIssuer("Ferretería Central", "131000009", false);
    private static final InvoiceIssuer ELECTRONIC = new InvoiceIssuer("Ferretería Central", "131000009", true);
    private static final List<Line> ALL = List.of(new Line(0, new BigDecimal("2")), new Line(1, BigDecimal.ONE));
    private static final CashPayment CASH = paid(10);

    @Autowired private CreditNoteService service;
    @Autowired private InvoiceService invoices;
    @Autowired private ReceivableService receivables;
    @Autowired private MovementService movements;
    @Autowired private NcfSequence sequences;
    @Autowired private ElectronicInvoiceService electronic;
    @Autowired private ElectronicInvoiceSender sender;
    @Autowired private ElectronicSimulationRepository simulation;
    @Autowired private InvoiceRepository repository;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        Invoices.insertAccounts(jdbc);
        for (var table : List.of("invoice_payments", "payment_sequences", "credit_note_lines", "credit_notes",
                "credit_note_sequences", "electronic_simulations", "electronic_invoices")) {
            jdbc.update("DELETE FROM " + table);
        }
        repository.deleteAll();
        for (var table : List.of("invoice_sequences", "ncf_sequences", "invoice_usage", "outbox_events")) {
            jdbc.update("DELETE FROM " + table);
        }
        NcfRanges.load(jdbc);
    }

    /** The other classes delete the invoices: a note would hold them back. */
    @AfterEach
    void removeNotes() {
        clean();
    }

    private Invoice issue(PaymentCondition condition, InvoiceIssuer issuer) {
        return invoices.create(new CreateInvoiceCommand(
            invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL, condition), UUID.randomUUID(), 0, issuer),
            WITH_TAX_ID, ITEMS, ACTOR);
    }

    private static CreateCreditNoteCommand command(Invoice invoice, List<Line> lines, CashPayment refund) {
        return new CreateCreditNoteCommand(10, invoice.getId(), invoice.getVersion(), "Mercancía defectuosa", true,
            lines, refund,
            UUID.randomUUID());
    }

    private CreditNote credit(Invoice invoice, List<Line> lines, CashPayment refund) {
        return service.create(command(invoice, lines, refund), TRADITIONAL, ACTOR, "Ana Gómez", TODAY);
    }

    private String rejected(Invoice invoice, List<Line> lines, CashPayment refund) {
        var exception = assertThrows(ServiceException.class, () -> credit(invoice, lines, refund));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        return exception.getMessage();
    }

    private Invoice reload(Invoice invoice) {
        return invoices.get(10, invoice.getId());
    }

    private static void assertMoney(String expected, BigDecimal actual) {
        assertEquals(new BigDecimal(expected), actual);
    }

    private <T> List<T> events(String type, Class<T> payloadType) {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE event_type = ? ORDER BY created_at",
            String.class, type).stream().map(json -> JsonMapper.builder().build().readValue(json, payloadType))
            .toList();
    }

    private CreditNote creditOn(LocalDate day, Invoice invoice, List<Line> lines, CashPayment refund) {
        return service.create(command(invoice, lines, refund), TRADITIONAL, ACTOR, "Ana Gómez", day);
    }

    @Test
    void theItbisIsReturnedUpToThirtyDaysAfterTheInvoice() {
        var invoice = issue(PaymentCondition.CREDIT, TRADITIONAL);
        var one = List.of(new Line(0, BigDecimal.ONE));

        var onTime = creditOn(invoice.getIssueDate().plusDays(30), invoice, one, CashPayment.NONE);
        assertFalse(onTime.isItbisExcluded());
        assertMoney("162.00", onTime.getItbis());

        var late = creditOn(invoice.getIssueDate().plusDays(31), reload(invoice), one, CashPayment.NONE);
        assertTrue(late.isItbisExcluded());
        assertMoney("1000.00", late.getSubtotal());
        assertMoney("100.00", late.getDiscount());
        assertMoney("0.00", late.getItbis());
        assertMoney("900.00", late.getTotal());
        assertMoney("0.00", late.getLines().getFirst().getCredited().getItbis());
        assertMoney("900.00", late.getLines().getFirst().getCredited().getTotal());
    }

    @Test
    void aLateNoteForTheWholeInvoiceLeavesOnlyTheItbis() {
        var late = Invoices.ISSUE_DATE.plusDays(31);
        // 2624.00: 2300.00 of price and 324.00 of ITBIS.
        var owed = issue(PaymentCondition.CREDIT, TRADITIONAL);
        creditOn(late, owed, ALL, CashPayment.NONE);
        assertMoney("324.00", reload(owed).getBalance());
        assertEquals(PaymentStatus.PENDING, reload(owed).getPaymentStatus());

        var paid = issue(PaymentCondition.CASH, TRADITIONAL);
        assertMoney("2300.00", creditOn(late, paid, ALL, CASH).getRefunded());
        assertMoney("324.00", reload(paid).getCollected());
        assertMoney("0.00", reload(paid).getBalance());
    }

    @Test
    void aPartialReturnOfACashSaleRefundsTheMoneyAndRestocksTheProduct() {
        var invoice = issue(PaymentCondition.CASH, TRADITIONAL);
        var note = credit(invoice, List.of(new Line(0, BigDecimal.ONE)), CASH);

        assertEquals("NC-000001", note.getNumber());
        assertEquals("B0400000001", note.getNcf());
        assertEquals(invoice.getNcf(), note.getInvoiceNcf());
        assertMoney("1000.00", note.getSubtotal());
        assertMoney("100.00", note.getDiscount());
        assertMoney("162.00", note.getItbis());
        assertMoney("1062.00", note.getTotal());
        assertMoney("1062.00", note.getRefunded());

        var after = reload(invoice);
        assertMoney("1062.00", after.getCredited());
        assertMoney("1562.00", after.getCollected());
        assertMoney("0.00", after.getBalance());
        assertEquals(PaymentStatus.PAID, after.getPaymentStatus());

        Movement refund = movements.get(10, note.getId());
        assertEquals(MovementType.EXPENSE, refund.getType());
        assertEquals(MovementOrigin.CREDIT_NOTE_REFUND, refund.getOrigin());
        assertMoney("1062.00", refund.getAmount());
        assertEquals(account(10), refund.getAccountId());
        assertEquals(invoice.getId(), refund.getSourceId());

        var stock = events(StockMovementEvent.EVENT_TYPE, StockMovementEvent.class);
        assertEquals(2, stock.size());
        var stockMovementEvent = stock.stream().filter(event -> event.direction() == StockMovementEvent.Direction.IN)
            .findFirst().orElseThrow();
        assertEquals(invoice.getId(), stockMovementEvent.source().documentId());
        assertEquals(note.getId(), stockMovementEvent.partId());
        assertEquals(note.getNumber(), stockMovementEvent.partNumber());
        assertEquals(note.getIssueDate(), stockMovementEvent.documentDate());
        assertEquals(PRODUCT, stockMovementEvent.lines().getFirst().productId());
        assertEquals(0, BigDecimal.ONE.compareTo(stockMovementEvent.lines().getFirst().quantity()));

        var sale = events(SaleCreditedEvent.EVENT_TYPE, SaleCreditedEvent.class).getFirst().data();
        assertEquals(invoice.getId(), sale.saleId());
        assertEquals("1062.00", sale.total());
        assertEquals(new SaleCreditedEvent.Line(1, "1", "1000.00", "100.00", "162.00", "1062.00",
            SaleRecordedEvent.ItemType.PRODUCT), sale.lines().getFirst());
        assertEquals("0.00", sale.balanceReduced());
        assertEquals("1062.00", sale.refunded());
        assertEquals(SaleRecordedEvent.PaymentMethod.CASH, sale.refundMethod());
        assertEquals(account(10), sale.refundAccountId());
        assertTrue(sale.restocked());
        assertFalse(sale.itbisExcluded());
        assertNull(electronic.find(List.of(note.getId())).get(note.getId()));
    }

    @Test
    void anUnpaidInvoiceIsAnnulledWithoutMovingMoney() {
        var invoice = issue(PaymentCondition.CREDIT, TRADITIONAL);
        assertTrue(rejected(invoice, ALL, CASH).contains("refundMethod: " + CreditNoteErrors.NO_REFUND));
        var note = credit(invoice, ALL, CashPayment.NONE);
        assertEquals("NC-000001", note.getNumber(), "the rejected attempt did not use up a number");
        assertMoney("0.00", note.getRefunded());

        var after = reload(invoice);
        assertMoney("0.00", after.getBalance());
        assertMoney("0.00", after.getCollected());
        assertMoney("0.00", after.getNetTotal());
        assertEquals("lines[0].quantity: " + CreditNoteErrors.ONLY_LEFT.formatted("0"),
            rejected(after, List.of(new Line(0, BigDecimal.ONE)), CashPayment.NONE));
        assertThrows(ServiceException.class, () -> movements.get(10, note.getId()));
        assertEquals(List.of(note.getId()), service.list(10, invoice.getId()).stream().map(CreditNote::getId).toList());
    }

    @Test
    void aPartiallyCollectedInvoiceLowersTheBalanceFirstAndRefundsTheRest() {
        var invoice = issue(PaymentCondition.CREDIT, TRADITIONAL);
        receivables.register(new RegisterPaymentCommand(10, invoice.getId(), new BigDecimal("2000.00"), TODAY,
            PaymentMethod.CASH, account(10), null, null, invoice.getVersion(), UUID.randomUUID()), ACTOR, "Ana", TODAY, "REC-");
        invoice = reload(invoice);

        // 500 fits in the balance of 624: 124 is still owed.
        credit(invoice, List.of(new Line(1, BigDecimal.ONE)), CashPayment.NONE);
        invoice = reload(invoice);
        assertMoney("124.00", invoice.getBalance());
        assertMoney("2000.00", invoice.getCollected());
        assertEquals(PaymentStatus.PARTIAL, invoice.getPaymentStatus());

        var rest = List.of(new Line(0, new BigDecimal("2")));
        String missing = rejected(invoice, rest, CashPayment.NONE);
        assertTrue(missing.contains("refundMethod") && missing.contains("refundAccount"), missing);
        assertMoney("2000.00", credit(invoice, rest, CASH).getRefunded());
        invoice = reload(invoice);
        assertMoney("0.00", invoice.getBalance());
        assertMoney("0.00", invoice.getCollected());

        var notes = events(SaleCreditedEvent.EVENT_TYPE, SaleCreditedEvent.class).stream().map(SaleCreditedEvent::data).toList();
        assertEquals(List.of("500.00", "124.00"), notes.stream().map(SaleCreditedEvent.Data::balanceReduced).toList());
        assertEquals(List.of("0.00", "2000.00"), notes.stream().map(SaleCreditedEvent.Data::refunded).toList());
        assertNull(notes.getFirst().refundMethod());
        assertNull(notes.getFirst().refundAccountId());
    }

    /** What the customer withheld never came in: it is neither owed nor refunded, and the event lets accounting see it. */
    @Test
    void whatTheCustomerWithheldIsNotRefunded() {
        var invoice = issue(PaymentCondition.CREDIT, TRADITIONAL);
        receivables.register(new RegisterPaymentCommand(10, invoice.getId(), new BigDecimal("2624.00"), TODAY,
            PaymentMethod.CASH, account(10), null, null, invoice.getVersion(), UUID.randomUUID(), new BigDecimal("230.00"),
            new BigDecimal("324.00")), ACTOR, "Ana", TODAY, "REC-");
        credit(reload(invoice), ALL, CASH);

        var note = events(SaleCreditedEvent.EVENT_TYPE, SaleCreditedEvent.class).getFirst().data();
        assertEquals(List.of("2624.00", "0.00", "2070.00"), List.of(note.total(), note.balanceReduced(), note.refunded()));
    }

    @Test
    void theGoodsReturnToTheWarehouseTheyLeftFrom() {
        UUID warehouse = UUID.randomUUID();
        var invoice = invoices.create(new CreateInvoiceCommand(invoice(10, InvoiceStatus.ISSUED,
            InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT).withWarehouse(warehouse), UUID.randomUUID(), 0,
            TRADITIONAL), WITH_TAX_ID, ITEMS, ACTOR);
        credit(reload(invoice), List.of(new Line(0, BigDecimal.ONE)), CashPayment.NONE);

        var stockMovementEvent = events(StockMovementEvent.EVENT_TYPE, StockMovementEvent.class).stream()
            .filter(event -> event.direction() == StockMovementEvent.Direction.IN).findFirst().orElseThrow();
        assertEquals(warehouse, stockMovementEvent.lines().getFirst().warehouseId());
    }

    /** The line keeps the lot that was chosen, and what is credited goes back to it. */
    @Test
    void theGoodsReturnToTheLotOfTheirLine() {
        var base = invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT);
        var lines = List.of(base.lines().getFirst().withLot("MAY"), base.lines().getFirst());
        var invoice = reload(invoices.create(new CreateInvoiceCommand(new InvoiceCommand(10, base.customerId(), base.receiptType(),
            base.paymentCondition(), base.issueDate(), base.dueDate(), null, base.status(), lines, null, null, null, null),
            UUID.randomUUID(), 0, TRADITIONAL), WITH_TAX_ID, ITEMS, ACTOR));
        var note = credit(invoice, List.of(new Line(0, BigDecimal.ONE), new Line(1, BigDecimal.ONE)), CashPayment.NONE);

        assertEquals("MAY", invoice.getLines().getFirst().getLot());
        assertEquals("MAY", note.getLines().getFirst().getCredited().getLot());
        assertEquals(List.of("OUT 4 MAY 2", "IN 2 MAY 1"), events(StockMovementEvent.EVENT_TYPE, StockMovementEvent.class).stream()
            .sorted(java.util.Comparator.comparing(StockMovementEvent::direction).reversed()).map(event -> {
                var line = event.lines().getFirst();
                return event.direction() + " " + line.quantity().stripTrailingZeros().toPlainString() + " " + line.lots().getFirst().lot()
                    + " " + line.lots().getFirst().quantity().stripTrailingZeros().toPlainString();
            }).toList());
    }

    /** The first line has 2 units. Those of a note are not credited again, and the rest need not be said. */
    @Test
    void theSerialsOfTheLineComeBackOnce() {
        var base = invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT);
        var lines = List.of(base.lines().getFirst().withSerials(List.of("S1", "S2")), base.lines().getLast());
        var invoice = reload(invoices.create(new CreateInvoiceCommand(new InvoiceCommand(10, base.customerId(), base.receiptType(),
            base.paymentCondition(), base.issueDate(), base.dueDate(), null, base.status(), lines, null, null, null, null),
            UUID.randomUUID(), 0, TRADITIONAL), WITH_TAX_ID, ITEMS, ACTOR));
        var sold = events(StockMovementEvent.EVENT_TYPE, StockMovementEvent.class).getFirst();
        assertEquals(base.customerId(), sold.customerId());
        assertEquals(List.of("S1", "S2"), serials(sold));

        assertEquals("lines[0].serials: serialsMustMatch(quantity=1)",
            rejected(invoice, List.of(new Line(0, BigDecimal.ONE)), CashPayment.NONE));
        assertEquals("lines[0].serials: serialNotInDocument(serial=S9)",
            rejected(invoice, List.of(new Line(0, BigDecimal.ONE, List.of("S9"))), CashPayment.NONE));
        assertEquals("lines[0].serials: serialNotTracked",
            rejected(invoice, List.of(new Line(1, BigDecimal.ONE, List.of("S1"))), CashPayment.NONE));

        jdbc.update("TRUNCATE outbox_events");
        var note = credit(invoice, List.of(new Line(0, BigDecimal.ONE, List.of("S2"))), CashPayment.NONE);
        assertEquals(List.of("S2"), note.getLines().getFirst().getCredited().getSerials());
        assertEquals(List.of("S2"), serials(events(StockMovementEvent.EVENT_TYPE, StockMovementEvent.class).getFirst()));

        invoice = reload(invoice);
        assertEquals("lines[0].serials: serialNotInDocument(serial=S2)",
            rejected(invoice, List.of(new Line(0, BigDecimal.ONE, List.of("S2"))), CashPayment.NONE));
        var rest = credit(invoice, List.of(new Line(0, BigDecimal.ONE)), CashPayment.NONE);
        assertEquals(List.of("S1"), rest.getLines().getFirst().getCredited().getSerials());
    }

    /** A bottle of a box of 12, which can only be written as 0.0833 boxes. */
    @Test
    void aPartOfABoxReturnsItsUnits() {
        var line = new InvoiceLineCommand(PRODUCT, BigDecimal.ONE, new BigDecimal("1200.00"), BigDecimal.ZERO, new BigDecimal("18"), false)
            .withUnit("BOX", new BigDecimal("12"));
        var invoice = invoices.create(new CreateInvoiceCommand(invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL,
            PaymentCondition.CREDIT).withLines(List.of(line)), UUID.randomUUID(), 0, TRADITIONAL), WITH_TAX_ID, ITEMS, ACTOR);
        jdbc.update("TRUNCATE outbox_events");

        var note = credit(invoice, List.of(new Line(0, new BigDecimal("0.0833"))), CashPayment.NONE);

        assertEquals("BOX", note.getLines().getFirst().getCredited().getUnit());
        assertEquals(0, events(StockMovementEvent.EVENT_TYPE, StockMovementEvent.class).getFirst().lines().getFirst().quantity()
            .compareTo(BigDecimal.ONE));
        assertEquals("1", events(SaleCreditedEvent.EVENT_TYPE, SaleCreditedEvent.class).getFirst().data().lines().getFirst().quantity());
    }

    private static List<String> serials(StockMovementEvent event) {
        return event.lines().getFirst().lots().stream().map(StockMovementEvent.Lot::lot).toList();
    }

    @Test
    void severalPartialNotesAddUpExactlyToTheLine() {
        var line = new InvoiceLineCommand(PRODUCT, new BigDecimal("3"), new BigDecimal("33.35"), new BigDecimal("7.5"),
            new BigDecimal("18"), false);
        var base = invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT);
        var invoice = invoices.create(new CreateInvoiceCommand(new InvoiceCommand(10, base.customerId(), base.receiptType(),
            base.paymentCondition(), base.issueDate(), base.dueDate(), null, base.status(), List.of(line), null, null,
            taxes("0.10", "7.77", "9.26"), null),
            UUID.randomUUID(), 0, TRADITIONAL), WITH_TAX_ID, ITEMS, ACTOR);
        var itbis = BigDecimal.ZERO;
        var taxes = SaleTaxes.NONE;
        for (int i = 0; i < 6; i++) {
            var note = credit(reload(invoice), List.of(new Line(0, new BigDecimal("0.5"))), CashPayment.NONE);
            itbis = itbis.add(note.getItbis());
            taxes = taxes.plus(note.getTaxes());
            assertEquals(note.getNet().add(note.getItbis()).add(note.getTaxes().added()), note.getTotal());
        }
        assertMoney("0.00", reload(invoice).getNetTotal());
        assertEquals(invoice.getItbis(), itbis);
        assertEquals(invoice.getTaxes(), taxes);
    }

    @Test
    void theTipAndOtherTaxesAreReturnedInProportionToTheAmount() {
        var base = invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT);
        var invoice = invoices.create(new CreateInvoiceCommand(taxed(base, IncomeType.OTHER, taxes("23.00", "0", "230.00")),
            UUID.randomUUID(), 0, TRADITIONAL), WITH_TAX_ID, ITEMS, ACTOR);
        assertMoney("2877.00", invoice.getTotal());

        // 900.00 of the 2300.00, and after more than 30 days only the ITBIS is lost.
        var note = creditOn(invoice.getIssueDate().plusDays(31), invoice, List.of(new Line(0, BigDecimal.ONE)), CashPayment.NONE);
        assertEquals(IncomeType.OTHER, note.getIncomeType());
        assertEquals(taxes("9.00", "0.00", "90.00"), note.getTaxes());
        assertMoney("0.00", note.getItbis());
        assertMoney("999.00", note.getTotal());
        assertMoney("1878.00", reload(invoice).getBalance());

        var event = events(SaleCreditedEvent.EVENT_TYPE, SaleCreditedEvent.class).getFirst().data();
        assertTrue(event.itbisExcluded());
        assertEquals(List.of("90.00", "9.00", "0.00"), List.of(event.legalTip(), event.selectiveTax(), event.otherTaxes()));
    }

    @Test
    void repeatingTheKeyReturnsTheSameNoteAndAnOldVersionConflicts() {
        var invoice = issue(PaymentCondition.CREDIT, TRADITIONAL);
        var command = command(invoice, List.of(new Line(1, BigDecimal.ONE)), CashPayment.NONE);
        var first = service.create(command, TRADITIONAL, ACTOR, "Ana", TODAY);
        assertEquals(first.getId(), service.create(command, TRADITIONAL, ACTOR, "Ana", TODAY).getId());
        assertMoney("500.00", reload(invoice).getCredited());

        var stale = assertThrows(ServiceException.class, () -> credit(invoice, ALL, CashPayment.NONE));
        assertEquals(ErrorCode.ALREADY_EXISTS, stale.getCode());
        assertThrows(ServiceException.class, () -> service.list(11, invoice.getId()));
    }

    @Test
    void aDraftOrAnUnknownLineIsRejected() {
        var draft = invoices.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.DRAFT), UUID.randomUUID()), WITH_TAX_ID,
            ITEMS, ACTOR);
        assertEquals(CreditNoteErrors.DRAFT, rejected(draft, ALL, CASH));
        var invoice = issue(PaymentCondition.CASH, TRADITIONAL);
        assertEquals("lines[0].line: " + CreditNoteErrors.UNKNOWN_LINE,
            rejected(invoice, List.of(new Line(2, BigDecimal.ONE)), CASH));
    }

    @Test
    void anElectronicInvoiceIsCreditedOnceAcceptedAndTheNoteIsSentToo() {
        sequences.setRange(10, "E31", 1, 50, null);
        var invoice = issue(PaymentCondition.CREDIT, ELECTRONIC);
        assertEquals(CreditNoteErrors.NOT_ACCEPTED, rejected(invoice, ALL, CashPayment.NONE));
        sender.sendDue();
        assertTrue(rejected(invoice, ALL, CashPayment.NONE).startsWith("receiptType: rangeRequired(series=E34)"));

        // Even if the company went back to the traditional mode, an electronic one's note is electronic too.
        sequences.setRange(10, "E34", 7, 50, null);
        simulation.set(10, SimulatedResult.REJECTED);
        var note = credit(invoice, ALL, CashPayment.NONE);
        assertEquals("E340000000007", note.getNcf());
        sender.sendDue();
        assertEquals(ElectronicStatus.REJECTED, electronic.find(List.of(note.getId())).get(note.getId()).getStatus());

        simulation.set(10, SimulatedResult.ACCEPTED);
        assertEquals("E340000000008", service.resend(10, note.getId(), TODAY, ACTOR).getNcf());
        sender.sendDue();
        var sent = electronic.find(List.of(note.getId())).get(note.getId());
        assertEquals(ElectronicStatus.ACCEPTED, sent.getStatus());
        assertTrue(sent.getQrUrl().contains("ENCF=E340000000008"));
        assertMoney("2624.00", reload(invoice).getCredited());
        assertThrows(ServiceException.class, () -> service.resend(10, note.getId(), TODAY, ACTOR));
        assertThrows(ServiceException.class, () -> sequences.setRange(10, "E34", 8, 50, null), "already issued");
    }
}
