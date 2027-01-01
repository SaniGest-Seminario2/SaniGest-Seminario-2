package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.CUSTOMER;
import static com.sanigest.billing.support.Invoices.ISSUE_DATE;
import static com.sanigest.billing.support.Invoices.ITEMS;
import static com.sanigest.billing.support.Invoices.PRODUCT;
import static com.sanigest.billing.support.Invoices.WITH_TAX_ID;
import static com.sanigest.billing.support.Invoices.account;
import static com.sanigest.billing.support.Invoices.cash;
import static com.sanigest.billing.support.Invoices.insertAccounts;
import static com.sanigest.billing.support.Invoices.invoice;
import static com.sanigest.billing.support.Invoices.lines;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.AttachSupportCommand;
import com.sanigest.billing.dtos.command.CashPayment;
import com.sanigest.billing.dtos.command.CreateCreditNoteCommand;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.dtos.command.OpenSessionCommand;
import com.sanigest.billing.dtos.command.OpeningReceivable;
import com.sanigest.billing.dtos.command.QuoteCommand;
import com.sanigest.billing.dtos.command.RecurringInvoiceCommand;
import com.sanigest.billing.dtos.command.RegisterCollectionCommand;
import com.sanigest.billing.dtos.command.RegisterMovementCommand;
import com.sanigest.billing.dtos.command.RegisterPaymentCommand;
import com.sanigest.billing.dtos.command.SaveMoneyAccountCommand;
import com.sanigest.billing.dtos.command.StartingBalanceCommand;
import com.sanigest.billing.dtos.command.UpdateInvoiceCommand;
import com.sanigest.billing.dtos.command.VoidMovementCommand;
import com.sanigest.billing.dtos.integration.InvoiceIssuer;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.type.IncomeType;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.MoneyAccountType;
import com.sanigest.billing.enums.type.MovementType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.enums.type.RecurrenceFrequency;
import com.sanigest.contract.audit.event.DocumentAuditedEvent;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** What each operation of sales and collections leaves in the outbox for the company's audit log. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class DocumentAuditIntegrationTest {

    private static final UUID CREATOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID EDITOR = UUID.fromString("5a0d3c1e-7b42-4f6a-9e18-2c4d6e8f0a1b");
    private static final LocalDate TODAY = LocalDate.parse("2027-01-10");
    private static final InvoiceIssuer ISSUER = new InvoiceIssuer("Ferretería Central", "131000009", false);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private InvoiceService invoices;
    @Autowired private QuoteService quotes;
    @Autowired private RecurringInvoiceService recurringInvoices;
    @Autowired private CreditNoteService creditNotes;
    @Autowired private ReceivableService receivables;
    @Autowired private CashSessionService cash;
    @Autowired private OpeningReceivableService openings;
    @Autowired private MovementService movements;
    @Autowired private MoneyAccountService accounts;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void clean() {
        // With CASCADE, their lines and what points to them.
        jdbc.update("""
            TRUNCATE cash_sessions, quotes, invoices, recurring_invoices, manual_movements, money_accounts, invoice_sequences,
                ncf_sequences, quote_sequences, payment_sequences, credit_note_sequences, movement_sequences, invoice_usage,
                outbox_events CASCADE""");
        insertAccounts(jdbc);
        NcfRanges.load(jdbc);
    }

    private List<DocumentAuditedEvent.Data> recorded() {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE topic = ? ORDER BY created_at", String.class,
            DocumentAuditedEvent.DEFAULT_TOPIC).stream().map(json -> JSON.readValue(json, DocumentAuditedEvent.class).data())
            .toList();
    }

    private List<String> recordedActions() {
        return recorded().stream().map(data -> data.action() + " " + data.documentType() + " " + data.documentNumber()).toList();
    }

    private DocumentAuditedEvent.Data last() {
        return recorded().getLast();
    }

    /** {@code before -> after} of each field. */
    private static Map<String, String> changesOf(DocumentAuditedEvent.Data data) {
        return data.changes().stream().collect(Collectors.toMap(DocumentAuditedEvent.Change::field,
            change -> change.before() + " -> " + change.after()));
    }

    private static InvoiceCommand draftOf(String price, String notes) {
        var base = cash(10, InvoiceStatus.DRAFT);
        var line = new InvoiceLineCommand(PRODUCT, BigDecimal.TEN, new BigDecimal(price), BigDecimal.ZERO, BigDecimal.ZERO, true);
        return new InvoiceCommand(10, CUSTOMER, base.receiptType(), base.paymentCondition(), ISSUE_DATE, null, notes,
            InvoiceStatus.DRAFT, List.of(line), base.cashPayment(), null, null, null);
    }

    private Invoice create(InvoiceCommand values) {
        return invoices.create(new CreateInvoiceCommand(values, UUID.randomUUID()), WITH_TAX_ID, ITEMS, CREATOR);
    }

    private Invoice update(Invoice draft, InvoiceCommand values) {
        return invoices.update(new UpdateInvoiceCommand(draft.getId(), draft.getVersion(), values), WITH_TAX_ID, ITEMS, EDITOR);
    }

    private Invoice issueOnCredit() {
        return create(invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT));
    }

    @Test
    void loweringADraftFromFiftyToFortyFiveThousandSaysWhoDidItAndBothAmounts() {
        var draft = create(draftOf("5000.00", "Entrega en tienda"));
        update(draft, draftOf("4500.00", "Entrega en tienda"));

        assertEquals(List.of("CREATED SALES_INVOICE FAC-000001", "UPDATED SALES_INVOICE FAC-000001"), recordedActions());
        assertEquals(CREATOR, recorded().getFirst().actorUserId());
        var edition = last();
        assertEquals(EDITOR, edition.actorUserId());
        assertEquals(10, edition.companyId());
        assertEquals(draft.getId().toString(), edition.documentId());
        assertEquals(Map.of(
            "subtotal", "50000.00 -> 45000.00",
            "total", "50000.00 -> 45000.00",
            "lines." + PRODUCT, "Resma papel carta | 10 x 5000.00 -> Resma papel carta | 10 x 4500.00"), changesOf(edition));
    }

    @Test
    void savingADraftWithoutChangesOrRepeatingItsCreationRecordsNothing() {
        var command = new CreateInvoiceCommand(draftOf("5000.00", null), UUID.randomUUID());
        var draft = invoices.create(command, WITH_TAX_ID, ITEMS, CREATOR);
        invoices.create(command, WITH_TAX_ID, ITEMS, CREATOR);
        update(draft, draftOf("5000.00", null));

        assertEquals(List.of("CREATED SALES_INVOICE FAC-000001"), recordedActions());
    }

    @Test
    void anIssuedInvoiceCannotBeEditedAndItsChangeIsACreditNote() {
        var draft = create(cash(10, InvoiceStatus.DRAFT));
        var issued = update(draft, invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL,
            PaymentCondition.CREDIT));
        assertEquals(DocumentAuditedEvent.Action.ISSUED, last().action());
        assertEquals("DRAFT -> ISSUED", changesOf(last()).get("status"));
        assertEquals("null -> " + issued.getNcf(), changesOf(last()).get("ncf"));

        assertThrows(ServiceException.class, () -> update(issued, draftOf("4500.00", null)));
        assertEquals(2, recorded().size(), "a rejected edit leaves no record");

        var command = new CreateCreditNoteCommand(10, issued.getId(), issued.getVersion(), "Mercancía defectuosa", true,
            List.of(new CreateCreditNoteCommand.Line(1, BigDecimal.ONE)), CashPayment.NONE, UUID.randomUUID());
        var note = creditNotes.create(command, ISSUER, EDITOR, "Ana", ISSUE_DATE);
        creditNotes.create(command, ISSUER, EDITOR, "Ana", ISSUE_DATE);

        assertEquals(List.of("ISSUED CREDIT_NOTE " + note.getNumber(), "CREDITED SALES_INVOICE FAC-000001"),
            recordedActions().subList(2, 4));
        assertEquals(4, recorded().size(), "the repeated note is not recorded again");
        assertEquals("null -> 500.00", changesOf(recorded().get(2)).get("total"));
        assertEquals("Mercancía defectuosa", last().reason());
        assertEquals(EDITOR, last().actorUserId());
        assertEquals(Map.of("balance", "2624.00 -> 2124.00", "credited", "null -> 500.00", "creditNoteNumber",
            "null -> " + note.getNumber()), changesOf(last()));
    }

    @Test
    void aPaymentIsRecordedInItsReceiptAndInTheInvoice() {
        var invoice = issueOnCredit();
        var command = new RegisterPaymentCommand(10, invoice.getId(), new BigDecimal("1000.00"), TODAY, PaymentMethod.TRANSFER,
            account(10), "TRX-1", null, invoice.getVersion(), UUID.randomUUID());
        receivables.register(command, EDITOR, "Ana", TODAY, "REC-");
        receivables.register(command, EDITOR, "Ana", TODAY, "REC-");

        assertEquals(List.of("ISSUED SALES_INVOICE FAC-000001", "CREATED CUSTOMER_PAYMENT REC-000001",
            "PAID SALES_INVOICE FAC-000001"), recordedActions());
        assertEquals("null -> 1000.00", changesOf(recorded().get(1)).get("amount"));
        assertEquals(Map.of("balance", "2624.00 -> 1624.00", "paymentStatus", "PENDING -> PARTIAL", "paymentNumber",
            "null -> REC-000001"), changesOf(last()));
        assertEquals(EDITOR, last().actorUserId());
    }

    @Test
    void aRegisterCollectionRecordsOnePaymentForEachMethod() {
        var invoice = issueOnCredit();
        var session = cash.open(new OpenSessionCommand(10, BigDecimal.ZERO, 8, UUID.randomUUID()), EDITOR, "Ana");
        cash.collect(new RegisterCollectionCommand(10, session.getId(), invoice.getId(), invoice.getVersion(), List.of(
            new RegisterCollectionCommand.Tender(PaymentMethod.CARD, account(10), new BigDecimal("1000.00"), null),
            new RegisterCollectionCommand.Tender(PaymentMethod.CASH, account(10), new BigDecimal("2000.00"), null)), null,
            session.getVersion(), UUID.randomUUID()), EDITOR, "Ana", TODAY, "REC-");

        assertEquals(List.of("CREATED CUSTOMER_PAYMENT REC-000001", "PAID SALES_INVOICE FAC-000001",
            "CREATED CUSTOMER_PAYMENT REC-000002", "PAID SALES_INVOICE FAC-000001"), recordedActions().subList(1, 5));
        assertEquals("1624.00 -> 0.00", changesOf(last()).get("balance"));
    }

    @Test
    void aQuoteTellsItsEditionRejectionReopeningAndInvoice() {
        var values = new QuoteCommand(10, CUSTOMER, ISSUE_DATE.plusDays(15), "Entrega incluida", lines());
        var quote = quotes.create(values, "COT-", ISSUE_DATE, WITH_TAX_ID, ITEMS, UUID.randomUUID(), CREATOR);
        quote = quotes.update(quote.getId(), quote.getVersion(), values, ISSUE_DATE, WITH_TAX_ID, ITEMS, EDITOR);
        assertEquals(1, recorded().size(), "nothing changed");
        var longer = new QuoteCommand(10, CUSTOMER, ISSUE_DATE.plusDays(20), "Entrega incluida", lines());
        quote = quotes.update(quote.getId(), quote.getVersion(), longer, ISSUE_DATE, WITH_TAX_ID, ITEMS, EDITOR);
        assertEquals(Map.of("validUntil", "2027-01-04 -> 2027-01-09"), changesOf(last()));
        assertEquals(EDITOR, last().actorUserId());
        quote = quotes.changeStatus(10, quote.getId(), quote.getVersion(), true, EDITOR);
        quote = quotes.changeStatus(10, quote.getId(), quote.getVersion(), false, EDITOR);
        quotes.convert(10, quote.getId(), quote.getVersion(), ISSUE_DATE, EDITOR);

        assertEquals(List.of("CREATED QUOTE COT-000001", "UPDATED QUOTE COT-000001", "REJECTED QUOTE COT-000001",
            "UPDATED QUOTE COT-000001", "CREATED SALES_INVOICE FAC-000001", "UPDATED QUOTE COT-000001"), recordedActions());
        assertEquals(Map.of("status", "OPEN -> INVOICED", "invoiceNumber", "null -> FAC-000001"), changesOf(last()));
    }

    @Test
    void theDraftOfARecurringInvoiceIsCreatedByTheSystem() {
        var values = new RecurringInvoiceCommand(10, CUSTOMER, RecurrenceFrequency.MONTHLY, ISSUE_DATE, null, 0, "Iguala",
            lines(), IncomeType.RENTAL);
        var recurring = recurringInvoices.create(values, WITH_TAX_ID, ITEMS, UUID.randomUUID(), CREATOR);
        recurring = recurringInvoices.changeStatus(10, recurring.getId(), recurring.getVersion(), true, ISSUE_DATE, EDITOR);
        assertEquals(Map.of("status", "ACTIVE -> PAUSED"), changesOf(last()));
        assertEquals(EDITOR, last().actorUserId());
        recurring = recurringInvoices.changeStatus(10, recurring.getId(), recurring.getVersion(), false, ISSUE_DATE, EDITOR);
        assertTrue(recurringInvoices.createDueDraft(recurring.getId(), ISSUE_DATE));

        assertEquals(List.of("CREATED RECURRING_INVOICE null", "UPDATED RECURRING_INVOICE null",
            "UPDATED RECURRING_INVOICE null", "CREATED SALES_INVOICE FAC-000001"), recordedActions());
        assertNull(last().actorUserId());
    }

    @Test
    void anOpeningBalanceIsRecordedWhenImportedAndWhenDeleted() {
        var row = new OpeningReceivable("131000001", null, "A-1", LocalDate.parse("2026-11-10"), LocalDate.parse("2026-12-10"),
            new BigDecimal("1180.00"), new BigDecimal("180.00"));
        openings.importAll(10, List.of(row), List.of(WITH_TAX_ID), CREATOR, true);
        assertEquals(List.of(), recorded(), "checking the file writes nothing");
        openings.importAll(10, List.of(row), List.of(WITH_TAX_ID), CREATOR, false);
        openings.importAll(10, List.of(row), List.of(WITH_TAX_ID), CREATOR, false);
        openings.delete(10, UUID.fromString(last().documentId()), EDITOR);

        assertEquals(List.of("CREATED SALES_INVOICE A-1", "DELETED SALES_INVOICE A-1"), recordedActions());
        assertEquals("1180.00 -> null", changesOf(last()).get("total"));
        assertEquals(EDITOR, last().actorUserId());
    }

    @Test
    void aManualMovementTellsItsSupportAndWhyItWasVoided() {
        var command = new RegisterMovementCommand(10, MovementType.EXPENSE, TODAY, MovementCategory.OTHER_EXPENSE, null, "Agua",
            PaymentMethod.CASH, account(10), null, null, null, new BigDecimal("500.00"), null, UUID.randomUUID());
        var movement = movements.register(command, CREATOR, "Carla", TODAY);
        movements.register(command, CREATOR, "Carla", TODAY);
        for (String content : List.of("first", "first", "second")) {
            movements.attachSupport(new AttachSupportCommand(10, movement.getId(), "recibo.pdf", "application/pdf",
                content.getBytes()), EDITOR, "Ana");
        }
        movements.voidMovement(new VoidMovementCommand(10, movement.getId(), "Duplicado"), EDITOR, "Ana");

        String number = " MONEY_MOVEMENT " + movement.getNumber();
        assertEquals(List.of("CREATED" + number, "UPDATED" + number, "UPDATED" + number, "VOIDED" + number), recordedActions());
        assertEquals("null -> recibo.pdf", changesOf(recorded().get(1)).get("supportFile"));
        assertEquals(Map.of("supportContent", "null -> null"), changesOf(recorded().get(2)), "the content is never told");
        assertEquals("Duplicado", last().reason());
        assertEquals(List.of(), last().changes());
        assertEquals(EDITOR, last().actorUserId());
    }

    @Test
    void aMoneyAccountTellsItsEditionAndItsStartingBalance() {
        var bank = accounts.create(new SaveMoneyAccountCommand(10, null, "Banco BHD", MoneyAccountType.BANK, true), CREATOR);
        accounts.update(new SaveMoneyAccountCommand(10, bank.getId(), "Banco BHD", MoneyAccountType.BANK, true), EDITOR);
        accounts.update(new SaveMoneyAccountCommand(10, bank.getId(), "Banco BHD", MoneyAccountType.BANK, false), EDITOR);
        assertEquals(Map.of("active", "true -> false"), changesOf(last()));
        accounts.startWith(new StartingBalanceCommand(10, bank.getId(), new BigDecimal("900.00"), TODAY), TODAY, EDITOR);

        assertEquals(List.of("CREATED MONEY_ACCOUNT Banco BHD", "UPDATED MONEY_ACCOUNT Banco BHD",
            "UPDATED MONEY_ACCOUNT Banco BHD"), recordedActions());
        assertEquals(Map.of("startingBalance", "null -> 900.00", "startingDate", "null -> 2027-01-10"), changesOf(last()));
        assertFalse(recorded().stream().skip(1).anyMatch(data -> !EDITOR.equals(data.actorUserId())));
    }
}
