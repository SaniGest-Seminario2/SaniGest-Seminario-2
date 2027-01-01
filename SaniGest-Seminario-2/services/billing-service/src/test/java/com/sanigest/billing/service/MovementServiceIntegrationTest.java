package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.AttachSupportCommand;
import com.sanigest.billing.dtos.command.CashPayment;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceCommand;
import com.sanigest.billing.dtos.command.RegisterMovementCommand;
import com.sanigest.billing.dtos.command.RegisterPaymentCommand;
import com.sanigest.billing.dtos.command.SaveMoneyAccountCommand;
import com.sanigest.billing.dtos.command.StartingBalanceCommand;
import com.sanigest.billing.dtos.command.VoidMovementCommand;
import com.sanigest.billing.dtos.page.MovementPage;
import com.sanigest.billing.dtos.query.MovementQuery;
import com.sanigest.billing.dtos.summary.AccountBalance;
import com.sanigest.billing.dtos.summary.MovementSummary.CategoryTotal;
import com.sanigest.billing.dtos.summary.MovementSummary.DayFlow;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.MoneyAccount;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.enums.category.MoneyAccountName;
import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.billing.enums.category.MovementConcept;
import com.sanigest.billing.enums.category.MovementOrigin;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.MoneyAccountType;
import com.sanigest.billing.enums.type.MovementTaxType;
import com.sanigest.billing.enums.type.MovementType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.mappers.MovementGrpcMapper;
import com.sanigest.billing.messaging.consumer.SupplierPaymentConsumer;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.PaymentRepository;
import com.sanigest.billing.support.Invoices;
import com.sanigest.contract.billing.event.MoneyMovementEvent;
import com.sanigest.contract.billing.event.SaleRecordedEvent;
import com.sanigest.contract.billing.v1.CashFlowRequest;
import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.IncomingRecord;
import com.sanigest.messaging.kafka.contract.MessagingService;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** Income and expenses on a real PostgreSQL: collections, payments received over Kafka and manual ones. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class MovementServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate TODAY = LocalDate.parse("2027-01-25");
    private static final Instant CREATED_AT = Instant.parse("2026-01-20T12:00:00Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private InvoiceService invoices;
    @Autowired private ReceivableService receivables;
    @Autowired private MovementService service;
    @Autowired private SupplierPaymentMovementService supplierPayments;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private MoneyAccountService accounts;
    @Autowired private JdbcTemplate jdbc;

    private SupplierPaymentConsumer consumer;

    @BeforeEach
    @AfterEach
    void clean() {
        paymentRepository.deleteAll();
        invoiceRepository.deleteAll();
        for (String table : List.of("manual_movements", "supplier_payment_movements", "money_accounts", "rejected_movement_messages",
                "movement_sequences", "invoice_sequences", "ncf_sequences", "payment_sequences", "outbox_events")) {
            jdbc.update("DELETE FROM " + table);
        }
        NcfRanges.load(jdbc);
        consumer = new SupplierPaymentConsumer(Mockito.mock(MessagingService.class), supplierPayments,
            SupplierPaymentRegisteredEvent.DEFAULT_TOPIC, ConsumerOptions.defaults());
    }

    private static MovementQuery all() {
        return query("", null, null, null, null);
    }

    private static MovementQuery query(String text, LocalDate from, MovementType type, MovementOrigin origin,
            MovementCategory category) {
        return new MovementQuery(10, 0, 20, text, from, null, type, origin, null, category);
    }

    private MovementPage<String> list(MovementQuery query) {
        return service.list(query, Movement::getNumber);
    }

    private UUID accountId(String name) {
        return accounts.list(10).stream().filter(account -> nameOf(account).equals(name)).findFirst()
            .orElseThrow().getId();
    }

    /** The one the company wrote or, if it has not named it, its code. */
    private static String nameOf(MoneyAccount account) {
        return account.getNameCode() == null ? account.getName() : account.getNameCode().name();
    }

    private RegisterMovementCommand manual(MovementType type, MovementCategory category, String concept, String amount,
            String date, UUID key) {
        boolean transfer = type == MovementType.INTERNAL_TRANSFER;
        return new RegisterMovementCommand(10, type, LocalDate.parse(date), category,
            category == MovementCategory.TAX_PAYMENT ? MovementTaxType.ITBIS : null, concept,
            transfer ? null : PaymentMethod.CASH, accountId("GENERAL_CASH"),
            transfer ? accountId("PETTY_CASH") : null, null, null, new BigDecimal(amount), null, key);
    }

    private Movement register(MovementType type, MovementCategory category, String concept, String amount, String date) {
        return service.register(manual(type, category, concept, amount, date, UUID.randomUUID()), ACTOR, "Carla", TODAY);
    }

    private List<MoneyMovementEvent> published() {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE topic = ? ORDER BY created_at", String.class,
            MoneyMovementEvent.DEFAULT_TOPIC).stream().map(json -> JSON.readValue(json, MoneyMovementEvent.class)).toList();
    }

    @Test
    void publishesAManualMovementOnceAndThenItsVoiding() {
        var command = manual(MovementType.EXPENSE, MovementCategory.TAX_PAYMENT, "IT-1 de Ana Pérez", "500.00", "2027-01-20",
            UUID.randomUUID());
        var movement = service.register(command, ACTOR, "Carla", TODAY);
        service.register(command, ACTOR, "Carla", TODAY);
        assertEquals(MovementTaxType.ITBIS, movement.getTaxType());
        service.voidMovement(new VoidMovementCommand(10, movement.getId(), "Duplicado"), ACTOR, "Carla");

        var events = published();
        assertEquals(List.of(MoneyMovementEvent.RECORDED_EVENT_TYPE, MoneyMovementEvent.VOIDED_EVENT_TYPE),
            events.stream().map(MoneyMovementEvent::eventType).toList());
        var expected = new MoneyMovementEvent.Data(movement.getId(), 10, movement.getNumber(), MoneyMovementEvent.Type.EXPENSE,
            "TAX_PAYMENT", "2027-01-20", "500.00", accountId("GENERAL_CASH"), null, SaleRecordedEvent.PaymentMethod.CASH, ACTOR,
            MoneyMovementEvent.TaxType.ITBIS);
        assertEquals(List.of(expected, expected), events.stream().map(MoneyMovementEvent::data).toList());
        // Nothing a person wrote.
        assertFalse(jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE topic = ?", String.class,
            MoneyMovementEvent.DEFAULT_TOPIC).stream().anyMatch(json -> json.contains("Ana") || json.contains("Duplicado")));
    }

    @Test
    void anInternalTransferIsPublishedWithItsTwoAccounts() {
        register(MovementType.INTERNAL_TRANSFER, null, "Fondo", "100.00", "2027-01-20");

        var data = published().getFirst().data();
        assertEquals(accountId("GENERAL_CASH"), data.accountId());
        assertEquals(accountId("PETTY_CASH"), data.destinationAccountId());
        assertNull(data.category());
        assertNull(data.method());
        assertNull(data.taxType());
    }

    private Invoice collect(String amount, String date, String reference) {
        var invoice = invoices.create(new CreateInvoiceCommand(invoice(10, InvoiceStatus.ISSUED,
            InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT), UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);
        receivables.register(new RegisterPaymentCommand(10, invoice.getId(), new BigDecimal(amount),
            LocalDate.parse(date), PaymentMethod.TRANSFER, accountId("GENERAL_CASH"), reference, null, invoice.getVersion(), UUID.randomUUID()),
            ACTOR, "Ana", TODAY, "REC-");
        return invoice;
    }

    private static SupplierPaymentRegisteredEvent paid(UUID paymentId, String number, String amount, String date,
            PurchaseRecordedEvent.Type type, String expenseCategory) {
        return SupplierPaymentRegisteredEvent.of(CREATED_AT, new SupplierPaymentRegisteredEvent.Data(paymentId, 10,
            number, UUID.randomUUID(), "COM-000001", type, "Alquiler del local", expenseCategory, null, "Inmobiliaria Sur",
            date, SupplierPaymentRegisteredEvent.Method.CARD, amount, null, null, "Carla Contable",
            CREATED_AT, null, null, null, null, null));
    }

    private void receive(String payload, String eventId, long offset) {
        consumer.onRecord(new IncomingRecord(SupplierPaymentRegisteredEvent.DEFAULT_TOPIC, 0, offset, "10", payload,
            CREATED_AT, eventId == null ? Map.of() : Map.of(MessagingService.EVENT_ID_HEADER, eventId)));
    }

    private void receive(SupplierPaymentRegisteredEvent event, long offset) {
        receive(JSON.writeValueAsString(event), event.id(), offset);
    }

    @Test
    void joinsCollectionsSupplierPaymentsAndManualMovements() {
        var invoice = collect("300.00", "2027-01-20", "TRX-77");
        receive(paid(UUID.randomUUID(), "PAG-000001", "120.00", "2027-01-21", PurchaseRecordedEvent.Type.EXPENSE,
            "RENT"), 1);
        register(MovementType.EXPENSE, MovementCategory.OTHER_EXPENSE, "Multa", "30.00", "2027-01-21");
        register(MovementType.INTERNAL_TRANSFER, null, "Reposición de caja", "5000.00", "2027-01-22");

        var result = list(all());
        assertEquals(List.of("MOV-000002", "MOV-000001", "PAG-000001", "REC-000001"), result.page().items());
        var summary = result.summary();
        assertEquals(new BigDecimal("300.00"), summary.income());
        assertEquals(new BigDecimal("150.00"), summary.expense());
        assertEquals(new BigDecimal("150.00"), summary.net());
        assertEquals(List.of(
            new DayFlow(LocalDate.parse("2027-01-20"), new BigDecimal("300.00"), new BigDecimal("0.00")),
            new DayFlow(LocalDate.parse("2027-01-21"), new BigDecimal("0.00"), new BigDecimal("150.00"))),
            summary.byDay());
        assertEquals(List.of(new CategoryTotal(MovementCategory.RENT, new BigDecimal("120.00")),
            new CategoryTotal(MovementCategory.OTHER_EXPENSE, new BigDecimal("30.00"))), summary.expensesByCategory());
        assertEquals(List.of(MovementCategory.OTHER_EXPENSE, MovementCategory.CUSTOMER_PAYMENT, MovementCategory.RENT), summary.categories());

        var collection = service.list(query("", null, null, MovementOrigin.COLLECTION, null), movement -> movement)
            .page().items()
            .getFirst();
        assertEquals(invoice.getId(), collection.getSourceId());
        assertNull(collection.getConcept());
        assertEquals(MovementConcept.COLLECTION, collection.getConceptCode());
        assertEquals(invoice.getNumber(), collection.getSourceNumber());
        assertEquals(MoneyAccountName.GENERAL_CASH, collection.getAccountNameCode());
        assertEquals("Ana", collection.getCreatedByName());
        assertEquals(collection.getId(), service.get(10, collection.getId()).getId());
    }

    /** "section type category total" of each line; the manual ones, with an asterisk. */
    private List<String> cashFlow(String from, String to) {
        return service.cashFlow(10, LocalDate.parse(from), LocalDate.parse(to)).lines().stream()
            .map(line -> line.activity() + " " + line.type() + " " + line.category() + " " + line.total()
                + (line.manual() ? " *" : ""))
            .toList();
    }

    /** A collection with ISR withheld and another that is only the ITBIS certificate. */
    @Test
    void whatTheCustomerWithholdsSettlesTheInvoiceButIsNotMoney() {
        var invoice = invoices.create(new CreateInvoiceCommand(invoice(10, InvoiceStatus.ISSUED,
            InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT), UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);
        var itbis = invoice.getItbis();
        var date = LocalDate.parse("2027-01-05");
        var first = receivables.register(new RegisterPaymentCommand(10, invoice.getId(), new BigDecimal("1000.00"), date,
            PaymentMethod.CASH, accountId("GENERAL_CASH"), null, null, invoice.getVersion(), UUID.randomUUID(),
            new BigDecimal("100.00"), null), ACTOR, "Ana", TODAY, "REC-");
        assertEquals(new BigDecimal("900.00"), first.payment().getReceived());
        assertEquals(invoice.getTotal().subtract(new BigDecimal("1000.00")), first.invoice().getBalance());
        assertEquals(itbis, receivables.get(10, invoice.getId(), true, TODAY).withholdable().itbis());

        // The certificate of the withheld ITBIS arrives later: it settles that part without any money coming in.
        var second = receivables.register(new RegisterPaymentCommand(10, invoice.getId(), itbis, date, null, null, null,
            null, first.invoice().getVersion(), UUID.randomUUID(), null, itbis), ACTOR, "Ana", TODAY, "REC-");
        assertEquals(itbis, second.invoice().getItbisWithheld());
        assertEquals(0, second.payment().getReceived().signum());

        var page = list(all());
        assertEquals(List.of("REC-000001"), page.page().items());
        assertEquals(new BigDecimal("900.00"), page.summary().income());

        var error = org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class,
            () -> receivables.register(new RegisterPaymentCommand(10, invoice.getId(), new BigDecimal("50.00"), date,
                PaymentMethod.CASH, accountId("GENERAL_CASH"), null, null, second.invoice().getVersion(),
                UUID.randomUUID(), null, new BigDecimal("0.01")), ACTOR, "Ana", TODAY, "REC-"));
        assertEquals("itbisWithheld: itbisOverBilled(amount=0.00)", error.getMessage());
    }

    @Test
    void cashFlowGroupsTheSameMoneyByActivity() {
        startWith("GENERAL_CASH", "1000.00", "2027-01-01");
        collect("300.00", "2027-01-20", "TRX-77");
        collect("50.00", "2027-01-22", "TRX-78");
        receive(paid(UUID.randomUUID(), "PAG-000001", "120.00", "2027-01-21", PurchaseRecordedEvent.Type.EXPENSE,
            "RENT"), 1);
        receive(paid(UUID.randomUUID(), "PAG-000002", "700.00", "2027-01-21", PurchaseRecordedEvent.Type.ASSET,
            null), 2);
        // One paid on credit and another for cash: the same category, a single line.
        receive(paid(UUID.randomUUID(), "PAG-000003", "20.00", "2027-01-21", PurchaseRecordedEvent.Type.PURCHASE,
            null), 3);
        receive(cashPurchase(SupplierPaymentRegisteredEvent.Method.CASH, null), 4);
        register(MovementType.INCOME, MovementCategory.LOAN_RECEIVED, "Banco", "900.00", "2027-01-21");
        register(MovementType.EXPENSE, MovementCategory.OWNER_WITHDRAWAL, "Retiro", "40.00", "2027-01-21");
        register(MovementType.INCOME, MovementCategory.BANK_INTEREST, "Enero", "5.00", "2027-01-21");
        register(MovementType.INTERNAL_TRANSFER, null, "Reposición de caja", "60.00", "2027-01-22");
        voidIt(register(MovementType.EXPENSE, MovementCategory.OTHER_EXPENSE, "Equivocado", "9.00", "2027-01-21").getId());
        register(MovementType.EXPENSE, MovementCategory.OTHER_EXPENSE, "Fuera del período", "7.00", "2027-01-23");

        assertEquals(List.of("OPERATING INCOME CUSTOMER_PAYMENT 350.00", "OPERATING INCOME BANK_INTEREST 5.00 *",
            "OPERATING EXPENSE RENT 120.00", "OPERATING EXPENSE GOODS_PURCHASE 100.00",
            "INVESTING EXPENSE OTHER_ASSET 700.00",
            "FINANCING INCOME LOAN_RECEIVED 900.00 *", "FINANCING EXPENSE OWNER_WITHDRAWAL 40.00 *"),
            cashFlow("2027-01-20", "2027-01-22"));
        assertEquals(List.of(), cashFlow("2027-01-01", "2027-01-19"));

        // Payments without an account do not move the balance, although they are in the flow.
        var response = new MovementGrpcMapper().toCashFlow(
            service.cashFlow(10, LocalDate.parse("2027-01-20"), LocalDate.parse("2027-01-22")));
        assertEquals("1000.00", response.getOpeningBalance());
        assertEquals("2155.00", response.getClosingBalance());
        assertEquals("", new MovementGrpcMapper().toCashFlow(
            service.cashFlow(11, LocalDate.parse("2027-01-20"), LocalDate.parse("2027-01-22"))).getOpeningBalance());
        // A cash flow belongs to a period: without both dates there is no report.
        for (var request : List.of(CashFlowRequest.newBuilder().setCompanyId(10).setFrom("2027-01-20").build(),
                CashFlowRequest.newBuilder().setCompanyId(10).setFrom("2027-01-20").setTo("2027-01-19").build())) {
            assertFails(ErrorCode.INVALID_ARGUMENT, () -> new MovementGrpcMapper().toRange(request));
        }
    }

    private Invoice cashSale(CashPayment payment) {
        var values = invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CASH);
        return invoices.create(new CreateInvoiceCommand(new InvoiceCommand(10, values.customerId(), values.receiptType(),
            values.paymentCondition(), values.issueDate(), null, null, values.status(), values.lines(), payment,
            null, null, null),
            UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);
    }

    private Movement byOrigin(MovementOrigin origin) {
        var page = service.list(query("", null, null, origin, null), movement -> movement).page();
        assertEquals(1, page.totalElements());
        return page.items().getFirst();
    }

    @Test
    void cashSalesAreIncomeOnTheirIssueDate() {
        collect("300.00", "2027-01-20", "TRX-77");
        var invoice = cashSale(new CashPayment(PaymentMethod.CARD, accountId("CARDS_RECEIVABLE"), "V-1"));
        invoices.create(new CreateInvoiceCommand(Invoices.invoice(10, InvoiceStatus.DRAFT,
            InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT), UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);

        // The draft does not count, and the credit one only through its collection.
        assertEquals(List.of("REC-000001", "FAC-000002"), list(all()).page().items());
        assertEquals(new BigDecimal("300.00").add(invoice.getTotal()), list(all()).summary().income());
        var sale = byOrigin(MovementOrigin.CASH_SALE);
        assertEquals(invoice.getIssueDate(), sale.getDate());
        assertEquals(MovementType.INCOME, sale.getType());
        assertEquals(MovementCategory.CASH_SALE, sale.getCategory());
        assertEquals(PaymentMethod.CARD, sale.getMethod());
        assertEquals(MoneyAccountName.CARDS_RECEIVABLE, sale.getAccountNameCode());
        assertEquals(invoice.getId(), sale.getSourceId());
        assertNull(sale.getCreatedByName());
    }

    @Test
    void oldCashSalesAppearWithoutMethodNorAccount() {
        cashSale(new CashPayment(PaymentMethod.CASH, accountId("GENERAL_CASH"), null));
        jdbc.update("UPDATE invoices SET payment_method = NULL, payment_account_id = NULL");
        var sale = byOrigin(MovementOrigin.CASH_SALE);
        assertNull(sale.getMethod());
        assertNull(sale.getAccountId());
        assertEquals("", new MovementGrpcMapper().toDetail(sale).getCreatedBy());
    }

    private SupplierPaymentRegisteredEvent cashPurchase(SupplierPaymentRegisteredEvent.Method method, UUID account) {
        var id = UUID.randomUUID();
        return SupplierPaymentRegisteredEvent.of(CREATED_AT, new SupplierPaymentRegisteredEvent.Data(id, 10,
            "CMP-000001", id, "CMP-000001", PurchaseRecordedEvent.Type.PURCHASE, "Papel", null, null, "Papelera",
            "2027-01-21", method, "80.00", null, null, null, CREATED_AT, account, null, null, null, null));
    }

    @Test
    void cashPurchasesAreExpensesAndAnUnknownAccountStaysUnspecified() {
        receive(cashPurchase(SupplierPaymentRegisteredEvent.Method.CASH, accountId("PETTY_CASH")), 1);
        var purchase = byOrigin(MovementOrigin.CASH_PURCHASE);
        assertEquals("CMP-000001", purchase.getNumber());
        assertEquals(MovementType.EXPENSE, purchase.getType());
        assertEquals(MovementCategory.GOODS_PURCHASE, purchase.getCategory());
        assertEquals(MoneyAccountName.PETTY_CASH, purchase.getAccountNameCode());

        // From another company, and an old one without a method or account: none goes to quarantine.
        receive(cashPurchase(SupplierPaymentRegisteredEvent.Method.CASH, accounts.list(11).getFirst().getId()), 2);
        receive(cashPurchase(null, null), 3);
        var rows = service.list(query("", null, null, MovementOrigin.CASH_PURCHASE, null), movement -> movement).page()
            .items();
        assertEquals(3, rows.size());
        assertEquals(1, rows.stream().filter(movement -> movement.getAccountId() != null).count());
        assertEquals(1, rows.stream().filter(movement -> movement.getMethod() == null).count());
    }

    private static SupplierPaymentRegisteredEvent note(SupplierPaymentRegisteredEvent.NoteKind kind,
            PurchaseRecordedEvent.Type type, String amount) {
        return SupplierPaymentRegisteredEvent.of(CREATED_AT, new SupplierPaymentRegisteredEvent.Data(UUID.randomUUID(),
            10, "NPR-000001", UUID.randomUUID(), "CMP-000001", type, "Papel", null, null, "Papelera", "2027-01-21",
            SupplierPaymentRegisteredEvent.Method.CASH, amount, null, "Dañada", "Ana", CREATED_AT, null, kind, "0.00", "0.00", amount));
    }

    @Test
    void whatASupplierRefundsIsIncomeAndADebitNoteIsExpense() {
        var refund = note(SupplierPaymentRegisteredEvent.NoteKind.CREDIT, PurchaseRecordedEvent.Type.PURCHASE, "118.00");
        receive(refund, 1);
        receive(refund, 2);
        var income = byOrigin(MovementOrigin.SUPPLIER_NOTE);
        assertEquals(MovementType.INCOME, income.getType());
        assertEquals(MovementCategory.SUPPLIER_REFUND, income.getCategory());
        assertNull(income.getConcept());
        assertEquals(MovementConcept.REFUND, income.getConceptCode());
        assertEquals("CMP-000001", income.getSourceNumber());
        assertEquals(refund.data().purchaseId(), income.getSourceId());

        receive(note(SupplierPaymentRegisteredEvent.NoteKind.DEBIT, PurchaseRecordedEvent.Type.PURCHASE, "11.80"), 3);
        receive(note(SupplierPaymentRegisteredEvent.NoteKind.CREDIT, PurchaseRecordedEvent.Type.ASSET, "500.00"), 4);
        assertEquals(List.of("OPERATING INCOME SUPPLIER_REFUND 118.00",
            "OPERATING EXPENSE GOODS_PURCHASE 11.80", "INVESTING INCOME ASSET_REFUND 500.00"),
            cashFlow("2027-01-20", "2027-01-22"));
    }

    /** A type that does not match its content is set aside: it would count a refund as a payment. */
    @Test
    void aNoteDisguisedAsAPaymentIsQuarantined() {
        var event = note(SupplierPaymentRegisteredEvent.NoteKind.CREDIT, PurchaseRecordedEvent.Type.PURCHASE, "118.00");
        receive(JSON.writeValueAsString(event).replace(SupplierPaymentRegisteredEvent.NOTE_EVENT_TYPE,
            SupplierPaymentRegisteredEvent.EVENT_TYPE), event.id(), 1);
        assertEquals(0, list(all()).page().totalElements());
        assertEquals("UNSUPPORTED_EVENT_TYPE",
            jdbc.queryForObject("SELECT reason FROM rejected_movement_messages", String.class));
    }

    @Test
    void filtersAndSearches() {
        collect("300.00", "2027-01-20", "TRX-77");
        register(MovementType.INCOME, MovementCategory.LOAN_RECEIVED, "Préstamo 100% aprobado", "900.00", "2027-01-23");

        assertEquals(List.of("REC-000001"), list(query("trx-77", null, null, null, null)).page().items());
        assertEquals(List.of("MOV-000001"), list(query("prestamo", null, null, null, null)).page().items());
        assertEquals(List.of("MOV-000001"), list(query("100%", null, null, null, null)).page().items());
        assertEquals(List.of("MOV-000001"),
            list(query("", LocalDate.parse("2027-01-21"), null, null, null)).page().items());
        assertTrue(list(query("", null, MovementType.EXPENSE, null, null)).page().items().isEmpty());

        // When a category is chosen, the others are still available in the filter.
        var byCategory = list(query("", null, null, null, MovementCategory.LOAN_RECEIVED));
        assertEquals(List.of("MOV-000001"), byCategory.page().items());
        assertEquals(new BigDecimal("900.00"), byCategory.summary().income());
        assertEquals(List.of(MovementCategory.LOAN_RECEIVED, MovementCategory.CUSTOMER_PAYMENT), byCategory.summary().categories());
    }

    @Test
    void otherCompaniesSeeNothing() {
        var movement = register(MovementType.INCOME, MovementCategory.OTHER_INCOME, "Venta de equipo", "10.00", "2027-01-20");
        assertEquals(0, service.list(new MovementQuery(11, 0, 20, "", null, null, null, null, null, null),
            candidate -> candidate)
            .page().totalElements());
        var foreign = assertThrows(ServiceException.class, () -> service.get(11, movement.getId()));
        assertEquals(ErrorCode.NOT_FOUND, foreign.getCode());
    }

    @Test
    void registersOncePerKeyAndNeverInTheFuture() {
        var key = UUID.randomUUID();
        var command = manual(MovementType.INCOME, MovementCategory.OTHER_INCOME, "Reembolso", "10.00", "2027-01-25", key);
        var first = service.register(command, ACTOR, "Carla", TODAY);
        assertEquals(first.getId(), service.register(command, ACTOR, "Carla", TODAY).getId());
        assertEquals(MoneyAccountName.GENERAL_CASH, first.getAccountNameCode());
        assertEquals("Carla", first.getCreatedByName());
        assertNotNull(first.getCreatedAt());

        var future = assertThrows(ServiceException.class,
            () -> register(MovementType.INCOME, MovementCategory.OTHER_INCOME, "Mañana", "10.00", "2027-01-26"));
        assertEquals(ErrorCode.INVALID_ARGUMENT, future.getCode());
        assertEquals(1, list(all()).page().totalElements());
    }

    private static void assertFails(ErrorCode code, Runnable action) {
        assertEquals(code, assertThrows(ServiceException.class, action::run).getCode());
    }

    @Test
    void accountsBelongToTheCompanyAndStartWithDefaults() {
        assertEquals(List.of("GENERAL_CASH", "PETTY_CASH", "CARDS_RECEIVABLE"),
            accounts.list(10).stream().map(MovementServiceIntegrationTest::nameOf).toList());
        var bank = accounts.create(new SaveMoneyAccountCommand(10, null, "Banco BHD", MoneyAccountType.BANK, true), ACTOR);
        assertEquals(4, accounts.list(10).size());
        assertEquals(3, accounts.list(11).size());
        assertFails(ErrorCode.ALREADY_EXISTS, () -> accounts.create(
            new SaveMoneyAccountCommand(10, null, "banco bhd", MoneyAccountType.BANK, true), ACTOR));
        assertFails(ErrorCode.NOT_FOUND, () -> accounts.update(
            new SaveMoneyAccountCommand(11, bank.getId(), "Ajena", MoneyAccountType.BANK, true), ACTOR));

        // Deactivated: it accepts no new movements; nor does one from another company.
        accounts.update(new SaveMoneyAccountCommand(10, bank.getId(), "BHD", MoneyAccountType.BANK, false), ACTOR);
        assertFails(ErrorCode.INVALID_ARGUMENT, () -> accounts.requireActive(10, bank.getId(), "account"));
        assertFails(ErrorCode.INVALID_ARGUMENT, () -> accounts.requireActive(11, accountId("PETTY_CASH"), "account"));
    }

    /** What is not stored is not seen by the unique index: it cannot be repeated in any language. */
    @Test
    void theNamesOfTheInitialAccountsCannotBeRepeated() {
        UUID pettyCash = accountId("PETTY_CASH");
        for (String name : List.of("caja general", "General Cash")) {
            assertFails(ErrorCode.ALREADY_EXISTS, () -> accounts.create(
                new SaveMoneyAccountCommand(10, null, name, MoneyAccountType.CASH, true), ACTOR));
            assertFails(ErrorCode.ALREADY_EXISTS, () -> accounts.update(
                new SaveMoneyAccountCommand(10, pettyCash, name, MoneyAccountType.CASH, true), ACTOR));
        }
    }

    @Test
    void anInitialAccountIsRenamedAndGoesBackToTheNameOfTheSystem() {
        UUID pettyCash = accountId("PETTY_CASH");
        var renamed = accounts.update(new SaveMoneyAccountCommand(10, pettyCash, "Caja del taller", MoneyAccountType.CASH, true), ACTOR);
        assertNull(renamed.getNameCode());
        assertEquals("Caja del taller", renamed.getName());

        // Its old name is free; while another one has it, it cannot go back.
        var another = accounts.create(new SaveMoneyAccountCommand(10, null, "Petty cash", MoneyAccountType.CASH, true), ACTOR);
        assertFails(ErrorCode.ALREADY_EXISTS, () -> accounts.update(
            new SaveMoneyAccountCommand(10, pettyCash, null, MoneyAccountType.CASH, true), ACTOR));
        accounts.update(new SaveMoneyAccountCommand(10, another.getId(), "Otra", MoneyAccountType.CASH, true), ACTOR);
        assertEquals(MoneyAccountName.PETTY_CASH, accounts.update(
            new SaveMoneyAccountCommand(10, pettyCash, null, MoneyAccountType.CASH, true), ACTOR).getNameCode());

        // One the company created has no other name.
        assertFails(ErrorCode.INVALID_ARGUMENT, () -> accounts.update(
            new SaveMoneyAccountCommand(10, another.getId(), null, MoneyAccountType.CASH, true), ACTOR));
    }

    private void startWith(String account, String amount, String date) {
        accounts.startWith(new StartingBalanceCommand(10, accountId(account), new BigDecimal(amount),
            LocalDate.parse(date)), TODAY, ACTOR);
    }

    /** "opening → closing" of each account, in the order of the list. */
    private List<String> balances(String from, String to) {
        return accounts.calculateBalances(10, from == null ? null : LocalDate.parse(from),
            to == null ? null : LocalDate.parse(to))
            .stream().map(accountBalance -> nameOf(accountBalance.account())
                + ": " + accountBalance.opening() + " → " + accountBalance.closing()).toList();
    }

    @Test
    void balancesCountMovementsFromTheStartingDate() {
        register(MovementType.INCOME, MovementCategory.OTHER_INCOME, "Anterior", "999.00", "2027-01-09");
        register(MovementType.INCOME, MovementCategory.OTHER_INCOME, "El mismo día", "100.00", "2027-01-10");
        register(MovementType.EXPENSE, MovementCategory.OTHER_EXPENSE, "Multa", "30.00", "2027-01-12");
        register(MovementType.INTERNAL_TRANSFER, null, "Reposición", "200.00", "2027-01-15");
        collect("300.00", "2027-01-20", "TRX-77");
        assertEquals(List.of("GENERAL_CASH: null → null", "PETTY_CASH: null → null", "CARDS_RECEIVABLE: null → null"),
            balances(null, null));
        assertTrue(list(all()).balances().stream().allMatch(accountBalance -> accountBalance.opening() == null));

        startWith("GENERAL_CASH", "1000.00", "2027-01-10");
        startWith("PETTY_CASH", "50.00", "2027-01-15");
        assertEquals(List.of("GENERAL_CASH: 1000.00 → 1170.00", "PETTY_CASH: 50.00 → 250.00",
            "CARDS_RECEIVABLE: null → null"), balances(null, null));
        // The opening one is that of the start of day "from"; "to" is included. Petty cash started within the period.
        assertEquals(List.of("GENERAL_CASH: 1100.00 → 870.00", "PETTY_CASH: 50.00 → 250.00",
            "CARDS_RECEIVABLE: null → null"), balances("2027-01-12", "2027-01-15"));
        // Before the opening balance it is unknown how much there was.
        assertEquals(List.of("GENERAL_CASH: 1000.00 → 1070.00", "PETTY_CASH: null → null",
            "CARDS_RECEIVABLE: null → null"), balances("2027-01-01", "2027-01-14"));
        assertEquals(List.of("GENERAL_CASH: 1170.00 → 1170.00", "PETTY_CASH: 250.00 → 250.00",
            "CARDS_RECEIVABLE: null → null"), balances("2027-01-21", null));

        // The list adds up the accounts with a balance and does not depend on the other filters.
        var page = list(query("", LocalDate.parse("2027-01-12"), MovementType.EXPENSE, null, null));
        assertEquals(new BigDecimal("1150.00"), AccountBalance.total(page.balances(), AccountBalance::opening));
        assertEquals(new BigDecimal("1420.00"), AccountBalance.total(page.balances(), AccountBalance::closing));
    }

    private static final byte[] PDF = "%PDF-1.7 prueba".getBytes(java.nio.charset.StandardCharsets.UTF_8);

    private Movement voidIt(java.util.UUID id) {
        return service.voidMovement(new VoidMovementCommand(10, id, "Importe equivocado"), ACTOR, "Ana");
    }

    private Movement attach(java.util.UUID id, String name, byte[] content) {
        return service.attachSupport(new AttachSupportCommand(10, id, name, "application/pdf", content), ACTOR, "Ana");
    }

    @Test
    void aVoidedMovementStaysListedButCountsNowhere() {
        startWith("GENERAL_CASH", "1000.00", "2027-01-10");
        startWith("PETTY_CASH", "0.00", "2027-01-10");
        register(MovementType.INCOME, MovementCategory.OTHER_INCOME, "Correcto", "100.00", "2027-01-12");
        var wrong = register(MovementType.EXPENSE, MovementCategory.OTHER_EXPENSE, "Equivocado", "30.00", "2027-01-12");
        var transfer = register(MovementType.INTERNAL_TRANSFER, null, "Reposición", "200.00", "2027-01-15");
        assertEquals(List.of("GENERAL_CASH: 1000.00 → 870.00", "PETTY_CASH: 0.00 → 200.00",
            "CARDS_RECEIVABLE: null → null"), balances(null, null));

        var voided = voidIt(wrong.getId());
        assertTrue(voided.isVoided());
        assertEquals("Importe equivocado", voided.getVoidReason());
        assertEquals("Ana", voided.getVoidedByName());
        assertEquals("Carla", voided.getCreatedByName());
        voidIt(transfer.getId());

        assertEquals(List.of("GENERAL_CASH: 1000.00 → 1100.00", "PETTY_CASH: 0.00 → 0.00",
            "CARDS_RECEIVABLE: null → null"), balances(null, null));
        var page = list(all());
        assertEquals(List.of("MOV-000003", "MOV-000002", "MOV-000001"), page.page().items());
        assertEquals(new BigDecimal("0.00"), page.summary().expense());
        assertEquals(new BigDecimal("100.00"), page.summary().net());
        assertEquals(List.of(), page.summary().expensesByCategory());
        assertEquals(1, page.summary().byDay().size());
        assertEquals(new BigDecimal("1100.00"), AccountBalance.total(page.balances(), AccountBalance::closing));

        assertFails(ErrorCode.ALREADY_EXISTS, () -> voidIt(wrong.getId()));
        assertFails(ErrorCode.ALREADY_EXISTS, () -> attach(wrong.getId(), "a.pdf", PDF));
    }

    @Test
    void onlyManualMovementsOfTheCompanyCanBeVoided() {
        collect("300.00", "2027-01-20", "TRX-77");
        var collection = service.list(all(), movement -> movement).page().items().getFirst();
        assertFails(ErrorCode.INVALID_ARGUMENT, () -> voidIt(collection.getId()));
        assertFails(ErrorCode.INVALID_ARGUMENT, () -> attach(collection.getId(), "a.pdf", PDF));
        assertFails(ErrorCode.NOT_FOUND, () -> voidIt(UUID.randomUUID()));
        var mine = register(MovementType.INCOME, MovementCategory.OTHER_INCOME, "Mío", "1.00", "2027-01-12");
        assertFails(ErrorCode.NOT_FOUND,
            () -> service.voidMovement(new VoidMovementCommand(11, mine.getId(), "x"), ACTOR, "Ana"));
    }

    @Test
    void keepsOneSupportThatCanBeReplacedAndSurvivesTheVoid() {
        var id = register(MovementType.INCOME, MovementCategory.OTHER_INCOME, "Con soporte", "1.00", "2027-01-12").getId();
        assertFails(ErrorCode.NOT_FOUND, () -> service.getSupport(10, id));
        attach(id, "borrador.pdf", PDF);
        byte[] large = java.util.Arrays.copyOf(PDF, 5 * 1024 * 1024);
        var movement = attach(id, "Recibo ñ.pdf", large);
        assertEquals("Recibo ñ.pdf", movement.getSupportName());
        assertEquals(large.length, movement.getSupportSize());
        assertEquals("Ana", movement.getSupportUploadedByName());
        voidIt(id);
        assertArrayEquals(large, service.getSupport(10, id).getContent());
        assertFails(ErrorCode.NOT_FOUND, () -> service.getSupport(11, id));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM movement_supports", Integer.class));
    }

    @Test
    void exportsTheWholeFilterWithVoidedOnesMarked() {
        register(MovementType.INCOME, MovementCategory.OTHER_INCOME, "=SUMA(A1); \"x\"", "1234.50", "2027-01-12");
        voidIt(register(MovementType.INTERNAL_TRANSFER, null, "Reposición", "200.00", "2027-01-13").getId());
        collect("300.00", "2027-01-11", "TRX-77");
        String csv = csv("es-DO");
        assertEquals(String.join("\r\n",
            "\uFEFF\"Referencia\";\"Fecha\";\"Concepto\";\"Categoría\";\"Tipo\";\"Origen\";\"Medio\";\"Importe\";\"Cuenta\";"
                + "\"Cuenta de destino\";\"Estado\"",
            "\"MOV-000002\";\"2027-01-13\";\"Reposición\";\"\";\"Transferencia interna\";\"Manual\";\"\";\"200.00\";"
                + "\"Caja general\";\"Caja chica\";\"Anulado\"",
            "\"MOV-000001\";\"2027-01-12\";\"'=SUMA(A1); \"\"x\"\"\";\"Otros ingresos\";\"Ingreso\";\"Manual\";\"Efectivo\";"
                + "\"1234.50\";\"Caja general\";\"\";\"Vigente\"",
            "\"REC-000001\";\"2027-01-11\";\"Cobro de FAC-000001\";\"Cobros de clientes\";\"Ingreso\";\"Cobros de clientes\";"
                + "\"Transferencia bancaria\";\"300.00\";\"Caja general\";\"\";\"Vigente\""), csv);
        var english = csv("en-US").split("\r\n");
        assertEquals("\uFEFF\"Reference\";\"Date\";\"Description\";\"Category\";\"Type\";\"Source\";\"Method\";\"Amount\";"
            + "\"Account\";\"To account\";\"Status\"", english[0]);
        assertEquals("\"REC-000001\";\"2027-01-11\";\"Payment for FAC-000001\";\"Customer payments\";\"Income\";"
            + "\"Customer payments\";\"Bank transfer\";\"300.00\";\"General cash\";\"\";\"Active\"", english[3]);

        jdbc.update("INSERT INTO manual_movements (id, company_id, number, type, movement_date, category, concept, method, "
            + "account_id, amount, idempotency_key, created_by, created_by_name, created_at) SELECT gen_random_uuid(), 10, "
            + "'X-' || n, 'INCOME', '2027-01-01', 'OTHER_INCOME', 'x', 'CASH', ?, 1, gen_random_uuid(), "
            + "gen_random_uuid(), 'x', now() FROM generate_series(1, 4998) n", accountId("GENERAL_CASH"));
        var error = assertThrows(ServiceException.class, () -> service.export(all(), List::size));
        assertEquals("exportTooLarge(total=5,001|max=5,000)", error.getMessage());
        assertEquals(5000, service.export(query("", null, MovementType.INCOME, null, null), List::size).intValue());
    }

    private String csv(String language) {
        return service.export(all(), movements -> new String(com.sanigest.billing.utils.export.MovementCsv.of(movements, language),
            java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    void findsWhatNobodyWroteByItsNameInAnyLanguage() {
        collect("300.00", "2027-01-20", "TRX-77");
        register(MovementType.EXPENSE, MovementCategory.BANK_FEES, "Cargo mensual", "5.00", "2027-01-21");
        receive(note(SupplierPaymentRegisteredEvent.NoteKind.CREDIT, PurchaseRecordedEvent.Type.PURCHASE, "118.00"), 1);
        for (String text : List.of("comisiones", "bank fees")) {
            assertEquals(List.of("MOV-000001"), list(query(text, null, null, null, null)).page().items(), text);
        }
        for (String text : List.of("Cobro de", "cobro de FAC-0", "payment for fac-000001", "fac-000001", "customer pay")) {
            assertEquals(List.of("REC-000001"), list(query(text, null, null, null, null)).page().items(), text);
        }
        for (String text : List.of("devolucion de cmp-000001", "refund for CMP")) {
            assertEquals(List.of("NPR-000001"), list(query(text, null, null, null, null)).page().items(), text);
        }
        assertTrue(list(query("cobro de cmp", null, null, null, null)).page().items().isEmpty());
        assertTrue(list(query("pago de 100%", null, null, null, null)).page().items().isEmpty());
    }

    @Test
    void aCategoryThisServiceDoesNotKnowGoesWithTheRest() {
        receive(paid(UUID.randomUUID(), "PAG-000001", "1.00", "2027-01-21", PurchaseRecordedEvent.Type.EXPENSE, "OTHER"), 1);
        receive(paid(UUID.randomUUID(), "PAG-000002", "1.00", "2027-01-21", PurchaseRecordedEvent.Type.EXPENSE, "ASSET_REFUND"), 2);
        assertEquals(List.of(MovementCategory.OTHER_OPERATING_EXPENSE), list(all()).summary().categories());
    }

    @Test
    void balancesIncludeCashSalesAndPurchasesOfTheirAccount() {
        var sale = cashSale(new CashPayment(PaymentMethod.CARD, accountId("CARDS_RECEIVABLE"), "V-1"));
        receive(cashPurchase(SupplierPaymentRegisteredEvent.Method.CASH, accountId("PETTY_CASH")), 1);
        receive(cashPurchase(null, null), 2);
        startWith("CARDS_RECEIVABLE", "0.00", sale.getIssueDate().toString());
        startWith("PETTY_CASH", "10.00", "2027-01-21");
        // Without an account it counts in none. A balance may be negative.
        assertEquals(List.of("GENERAL_CASH: null → null", "PETTY_CASH: 10.00 → -70.00",
            "CARDS_RECEIVABLE: 0.00 → " + sale.getTotal()), balances(null, null));
    }

    @Test
    void theStartingBalanceCanBeCorrectedButNotDatedInTheFuture() {
        startWith("GENERAL_CASH", "10.00", "2027-01-10");
        startWith("GENERAL_CASH", "20.00", "2027-01-11");
        var account = accounts.list(10).stream().filter(moneyAccount -> nameOf(moneyAccount).equals("GENERAL_CASH"))
            .findFirst().orElseThrow();
        assertEquals(new BigDecimal("20.00"), account.getStartingBalance());
        assertEquals(LocalDate.parse("2027-01-11"), account.getStartingDate());

        assertFails(ErrorCode.INVALID_ARGUMENT, () -> startWith("GENERAL_CASH", "1.00", "2027-01-26"));
        assertFails(ErrorCode.NOT_FOUND, () -> accounts.startWith(
            new StartingBalanceCommand(11, account.getId(), BigDecimal.TEN, TODAY), TODAY, ACTOR));
        // Renaming it does not erase it.
        accounts.update(new SaveMoneyAccountCommand(10, account.getId(), "Caja 1", MoneyAccountType.CASH, true), ACTOR);
        assertTrue(balances(null, null).contains("Caja 1: 20.00 → 20.00"));
    }

    @Test
    void renamingAnAccountShowsInItsMovements() {
        var movement = register(MovementType.INCOME, MovementCategory.OTHER_INCOME, "Venta", "10.00", "2027-01-20");
        accounts.update(new SaveMoneyAccountCommand(10, movement.getAccountId(), "Caja principal",
            MoneyAccountType.CASH, true), ACTOR);
        assertEquals("Caja principal", service.get(10, movement.getId()).getAccountName());
    }

    @Test
    void supplierPaymentsAreDeduplicatedAndInvalidMessagesQuarantined() {
        var event = paid(UUID.randomUUID(), "PAG-000001", "120.00", "2027-01-21", PurchaseRecordedEvent.Type.PURCHASE,
            null);
        receive(event, 1);
        receive(event, 2);
        assertEquals(1, list(all()).page().totalElements());
        assertEquals(List.of(MovementCategory.GOODS_PURCHASE), list(all()).summary().categories());

        receive("{", null, 3);
        receive(JSON.writeValueAsString(event), UUID.randomUUID().toString(), 4);
        receive("{", null, 3);
        assertEquals(List.of("INVALID_PAYLOAD", "EVENT_ID_MISMATCH"), jdbc.queryForList(
            "SELECT reason FROM rejected_movement_messages ORDER BY kafka_offset", String.class));
    }
}
