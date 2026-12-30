package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.AccountBalance;
import com.sanigest.billing.dtos.AttachSupportCommand;
import com.sanigest.billing.dtos.CashPayment;
import com.sanigest.billing.dtos.CreateInvoiceCommand;
import com.sanigest.billing.dtos.InvoiceCommand;
import com.sanigest.billing.mappers.MovementGrpcMapper;
import com.sanigest.billing.support.Invoices;
import com.sanigest.billing.dtos.MovementPage;
import com.sanigest.billing.dtos.MovementQuery;
import com.sanigest.billing.dtos.MovementSummary.CategoryTotal;
import com.sanigest.billing.dtos.MovementSummary.DayFlow;
import com.sanigest.billing.dtos.RegisterMovementCommand;
import com.sanigest.billing.dtos.RegisterPaymentCommand;
import com.sanigest.billing.dtos.SaveMoneyAccountCommand;
import com.sanigest.billing.dtos.StartingBalanceCommand;
import com.sanigest.billing.dtos.VoidMovementCommand;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.MoneyAccount;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.enums.InvoiceReceiptType;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.MoneyAccountType;
import com.sanigest.billing.enums.MovementOrigin;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.billing.enums.PaymentCondition;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.billing.messaging.SupplierPaymentConsumer;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.PaymentRepository;
import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;
import com.sanigest.contract.billing.v1.CashFlowRequest;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.IncomingRecord;
import com.sanigest.messaging.kafka.contract.MessagingService;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import tools.jackson.databind.json.JsonMapper;

/** Income and expenses on a real PostgreSQL, with db/movements.sql: collections, payments received over Kafka and manual ones. */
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
    @Autowired private DataSource dataSource;

    private SupplierPaymentConsumer consumer;

    @BeforeEach
    @AfterEach
    void clean() {
        paymentRepository.deleteAll();
        invoiceRepository.deleteAll();
        for (String table : List.of("manual_movements", "supplier_payment_movements", "money_accounts", "rejected_movement_messages",
                "movement_sequences", "invoice_sequences", "ncf_sequences", "payment_sequences")) {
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
            String category) {
        return new MovementQuery(10, 0, 20, text, from, null, type, origin, null, category);
    }

    private MovementPage<String> list(MovementQuery query) {
        return service.list(query, Movement::getNumber);
    }

    private UUID accountId(String name) {
        return accounts.list(10).stream().filter(a -> a.getName().equals(name)).findFirst().orElseThrow().getId();
    }

    private RegisterMovementCommand manual(MovementType type, String category, String concept, String amount,
            String date, UUID key) {
        boolean transfer = type == MovementType.INTERNAL_TRANSFER;
        return new RegisterMovementCommand(10, type, LocalDate.parse(date), category, concept,
            transfer ? null : PaymentMethod.CASH, accountId("Caja general"),
            transfer ? accountId("Caja chica") : null, null, null, new BigDecimal(amount), null, key);
    }

    private Movement register(MovementType type, String category, String concept, String amount, String date) {
        return service.register(manual(type, category, concept, amount, date, UUID.randomUUID()), ACTOR, "Carla", TODAY);
    }

    private Invoice collect(String amount, String date, String reference) {
        var invoice = invoices.create(new CreateInvoiceCommand(invoice(10, InvoiceStatus.ISSUED,
            InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT), UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);
        receivables.register(new RegisterPaymentCommand(10, invoice.getId(), new BigDecimal(amount),
            LocalDate.parse(date), PaymentMethod.TRANSFER, accountId("Caja general"), reference, null, invoice.getVersion(), UUID.randomUUID()),
            ACTOR, "Ana", TODAY, "REC-");
        return invoice;
    }

    private static SupplierPaymentRegisteredEvent paid(UUID paymentId, String number, String amount, String date,
            PurchaseRecordedEvent.Type type, String expenseCategory) {
        return SupplierPaymentRegisteredEvent.of(CREATED_AT, new SupplierPaymentRegisteredEvent.Data(paymentId, 10,
            number, UUID.randomUUID(), "COM-000001", type, "Alquiler del local", expenseCategory, null, "Inmobiliaria Sur",
            date, SupplierPaymentRegisteredEvent.Method.CARD, amount, null, null, "Carla Contable",
            CREATED_AT, null, null));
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
        register(MovementType.EXPENSE, "Otros egresos", "Multa", "30.00", "2027-01-21");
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
        assertEquals(List.of(new CategoryTotal("Alquiler", new BigDecimal("120.00")),
            new CategoryTotal("Otros egresos", new BigDecimal("30.00"))), summary.expensesByCategory());
        assertEquals(List.of("Alquiler", "Cobros de clientes", "Otros egresos"), summary.categories());

        var collection = service.list(query("", null, null, MovementOrigin.COLLECTION, null), m -> m).page().items()
            .getFirst();
        assertEquals(invoice.getId(), collection.getSourceId());
        assertEquals("Cobro de " + invoice.getNumber(), collection.getConcept());
        assertEquals("Caja general", collection.getAccountName());
        assertEquals("Ana", collection.getCreatedByName());
        assertEquals(collection.getId(), service.get(10, collection.getId()).getId());
    }

    /** "section type category total" of each line; the manual ones, with an asterisk. */
    private List<String> cashFlow(String from, String to) {
        return service.cashFlow(10, LocalDate.parse(from), LocalDate.parse(to)).lines().stream()
            .map(l -> l.activity() + " " + l.type() + " " + l.category() + " " + l.total() + (l.manual() ? " *" : ""))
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
            PaymentMethod.CASH, accountId("Caja general"), null, null, invoice.getVersion(), UUID.randomUUID(),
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
                PaymentMethod.CASH, accountId("Caja general"), null, null, second.invoice().getVersion(),
                UUID.randomUUID(), null, new BigDecimal("0.01")), ACTOR, "Ana", TODAY, "REC-"));
        assertEquals("itbisWithheld: Supera el ITBIS de la factura que falta por retener: 0.00", error.getMessage());
    }

    @Test
    void cashFlowGroupsTheSameMoneyByActivity() {
        startWith("Caja general", "1000.00", "2027-01-01");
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
        register(MovementType.INCOME, "Préstamo recibido", "Banco", "900.00", "2027-01-21");
        register(MovementType.EXPENSE, "Retiro de socios", "Retiro", "40.00", "2027-01-21");
        register(MovementType.INCOME, "Intereses bancarios", "Enero", "5.00", "2027-01-21");
        register(MovementType.INTERNAL_TRANSFER, null, "Reposición de caja", "60.00", "2027-01-22");
        voidIt(register(MovementType.EXPENSE, "Otros egresos", "Equivocado", "9.00", "2027-01-21").getId());
        register(MovementType.EXPENSE, "Otros egresos", "Fuera del período", "7.00", "2027-01-23");

        assertEquals(List.of("OPERATING INCOME Cobros de clientes 350.00", "OPERATING INCOME Intereses bancarios 5.00 *",
            "OPERATING EXPENSE Alquiler 120.00", "OPERATING EXPENSE Compras de mercancía 100.00",
            "INVESTING EXPENSE Otros activos 700.00",
            "FINANCING INCOME Préstamo recibido 900.00 *", "FINANCING EXPENSE Retiro de socios 40.00 *"),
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
            null, null),
            UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);
    }

    private Movement byOrigin(MovementOrigin origin) {
        var page = service.list(query("", null, null, origin, null), m -> m).page();
        assertEquals(1, page.totalElements());
        return page.items().getFirst();
    }

    @Test
    void cashSalesAreIncomeOnTheirIssueDate() {
        collect("300.00", "2027-01-20", "TRX-77");
        var invoice = cashSale(new CashPayment(PaymentMethod.CARD, accountId("Tarjetas por liquidar"), "V-1"));
        invoices.create(new CreateInvoiceCommand(Invoices.invoice(10, InvoiceStatus.DRAFT,
            InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT), UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);

        // The draft does not count, and the credit one only through its collection.
        assertEquals(List.of("REC-000001", "FAC-000002"), list(all()).page().items());
        assertEquals(new BigDecimal("300.00").add(invoice.getTotal()), list(all()).summary().income());
        var sale = byOrigin(MovementOrigin.CASH_SALE);
        assertEquals(invoice.getIssueDate(), sale.getDate());
        assertEquals(MovementType.INCOME, sale.getType());
        assertEquals("Ventas de contado", sale.getCategory());
        assertEquals(PaymentMethod.CARD, sale.getMethod());
        assertEquals("Tarjetas por liquidar", sale.getAccountName());
        assertEquals(invoice.getId(), sale.getSourceId());
        assertNull(sale.getCreatedByName());
    }

    @Test
    void oldCashSalesAppearWithoutMethodNorAccount() {
        cashSale(new CashPayment(PaymentMethod.CASH, accountId("Caja general"), null));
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
            "2027-01-21", method, "80.00", null, null, null, CREATED_AT, account, null));
    }

    @Test
    void cashPurchasesAreExpensesAndAnUnknownAccountStaysUnspecified() {
        receive(cashPurchase(SupplierPaymentRegisteredEvent.Method.CASH, accountId("Caja chica")), 1);
        var purchase = byOrigin(MovementOrigin.CASH_PURCHASE);
        assertEquals("CMP-000001", purchase.getNumber());
        assertEquals(MovementType.EXPENSE, purchase.getType());
        assertEquals("Compras de mercancía", purchase.getCategory());
        assertEquals("Caja chica", purchase.getAccountName());

        // From another company, and an old one without a method or account: none goes to quarantine.
        receive(cashPurchase(SupplierPaymentRegisteredEvent.Method.CASH, accounts.list(11).getFirst().getId()), 2);
        receive(cashPurchase(null, null), 3);
        var rows = service.list(query("", null, null, MovementOrigin.CASH_PURCHASE, null), m -> m).page().items();
        assertEquals(3, rows.size());
        assertEquals(1, rows.stream().filter(m -> m.getAccountId() != null).count());
        assertEquals(1, rows.stream().filter(m -> m.getMethod() == null).count());
    }

    private static SupplierPaymentRegisteredEvent note(SupplierPaymentRegisteredEvent.NoteKind kind,
            PurchaseRecordedEvent.Type type, String amount) {
        return SupplierPaymentRegisteredEvent.of(CREATED_AT, new SupplierPaymentRegisteredEvent.Data(UUID.randomUUID(),
            10, "NPR-000001", UUID.randomUUID(), "CMP-000001", type, "Papel", null, null, "Papelera", "2027-01-21",
            SupplierPaymentRegisteredEvent.Method.CASH, amount, null, "Dañada", "Ana", CREATED_AT, null, kind));
    }

    @Test
    void whatASupplierRefundsIsIncomeAndADebitNoteIsExpense() {
        var refund = note(SupplierPaymentRegisteredEvent.NoteKind.CREDIT, PurchaseRecordedEvent.Type.PURCHASE, "118.00");
        receive(refund, 1);
        receive(refund, 2);
        var income = byOrigin(MovementOrigin.SUPPLIER_NOTE);
        assertEquals(MovementType.INCOME, income.getType());
        assertEquals("Devoluciones de proveedores", income.getCategory());
        assertEquals("Devolución de CMP-000001", income.getConcept());
        assertEquals(refund.data().purchaseId(), income.getSourceId());

        receive(note(SupplierPaymentRegisteredEvent.NoteKind.DEBIT, PurchaseRecordedEvent.Type.PURCHASE, "11.80"), 3);
        receive(note(SupplierPaymentRegisteredEvent.NoteKind.CREDIT, PurchaseRecordedEvent.Type.ASSET, "500.00"), 4);
        assertEquals(List.of("OPERATING INCOME Devoluciones de proveedores 118.00",
            "OPERATING EXPENSE Compras de mercancía 11.80", "INVESTING INCOME Devoluciones de activos 500.00"),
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
        register(MovementType.INCOME, "Préstamo recibido", "Préstamo 100% aprobado", "900.00", "2027-01-23");

        assertEquals(List.of("REC-000001"), list(query("trx-77", null, null, null, null)).page().items());
        assertEquals(List.of("MOV-000001"), list(query("prestamo", null, null, null, null)).page().items());
        assertEquals(List.of("MOV-000001"), list(query("100%", null, null, null, null)).page().items());
        assertEquals(List.of("MOV-000001"),
            list(query("", LocalDate.parse("2027-01-21"), null, null, null)).page().items());
        assertTrue(list(query("", null, MovementType.EXPENSE, null, null)).page().items().isEmpty());

        // When a category is chosen, the others are still available in the filter.
        var byCategory = list(query("", null, null, null, "Préstamo recibido"));
        assertEquals(List.of("MOV-000001"), byCategory.page().items());
        assertEquals(new BigDecimal("900.00"), byCategory.summary().income());
        assertEquals(List.of("Cobros de clientes", "Préstamo recibido"), byCategory.summary().categories());
    }

    @Test
    void otherCompaniesSeeNothing() {
        var movement = register(MovementType.INCOME, "Otros ingresos", "Venta de equipo", "10.00", "2027-01-20");
        assertEquals(0, service.list(new MovementQuery(11, 0, 20, "", null, null, null, null, null, null), m -> m)
            .page().totalElements());
        var foreign = assertThrows(ServiceException.class, () -> service.get(11, movement.getId()));
        assertEquals(ErrorCode.NOT_FOUND, foreign.getCode());
    }

    @Test
    void registersOncePerKeyAndNeverInTheFuture() {
        var key = UUID.randomUUID();
        var command = manual(MovementType.INCOME, "Otros ingresos", "Reembolso", "10.00", "2027-01-25", key);
        var first = service.register(command, ACTOR, "Carla", TODAY);
        assertEquals(first.getId(), service.register(command, ACTOR, "Carla", TODAY).getId());
        assertEquals("Caja general", first.getAccountName());
        assertEquals("Carla", first.getCreatedByName());
        assertNotNull(first.getCreatedAt());

        var future = assertThrows(ServiceException.class,
            () -> register(MovementType.INCOME, "Otros ingresos", "Mañana", "10.00", "2027-01-26"));
        assertEquals(ErrorCode.INVALID_ARGUMENT, future.getCode());
        assertEquals(1, list(all()).page().totalElements());
    }

    private static void assertFails(ErrorCode code, Runnable action) {
        assertEquals(code, assertThrows(ServiceException.class, action::run).getCode());
    }

    @Test
    void accountsBelongToTheCompanyAndStartWithDefaults() {
        assertEquals(List.of("Caja chica", "Caja general", "Tarjetas por liquidar"),
            accounts.list(10).stream().map(MoneyAccount::getName).toList());
        var bank = accounts.create(new SaveMoneyAccountCommand(10, null, "Banco BHD", MoneyAccountType.BANK, true));
        assertEquals(4, accounts.list(10).size());
        assertEquals(3, accounts.list(11).size());
        assertFails(ErrorCode.ALREADY_EXISTS, () -> accounts.create(
            new SaveMoneyAccountCommand(10, null, "banco bhd", MoneyAccountType.BANK, true)));
        assertFails(ErrorCode.NOT_FOUND, () -> accounts.update(
            new SaveMoneyAccountCommand(11, bank.getId(), "Ajena", MoneyAccountType.BANK, true)));

        // Deactivated: it accepts no new movements; nor does one from another company.
        accounts.update(new SaveMoneyAccountCommand(10, bank.getId(), "BHD", MoneyAccountType.BANK, false));
        assertFails(ErrorCode.INVALID_ARGUMENT, () -> accounts.requireActive(10, bank.getId(), "account"));
        assertFails(ErrorCode.INVALID_ARGUMENT, () -> accounts.requireActive(11, accountId("Caja chica"), "account"));
    }

    private void startWith(String account, String amount, String date) {
        accounts.startWith(new StartingBalanceCommand(10, accountId(account), new BigDecimal(amount),
            LocalDate.parse(date)), TODAY);
    }

    /** "opening → closing" of each account, by name. */
    private List<String> balances(String from, String to) {
        return accounts.balances(10, from == null ? null : LocalDate.parse(from), to == null ? null : LocalDate.parse(to))
            .stream().map(b -> b.account().getName() + ": " + b.opening() + " → " + b.closing()).toList();
    }

    @Test
    void balancesCountMovementsFromTheStartingDate() {
        register(MovementType.INCOME, "Otros ingresos", "Anterior", "999.00", "2027-01-09");
        register(MovementType.INCOME, "Otros ingresos", "El mismo día", "100.00", "2027-01-10");
        register(MovementType.EXPENSE, "Otros egresos", "Multa", "30.00", "2027-01-12");
        register(MovementType.INTERNAL_TRANSFER, null, "Reposición", "200.00", "2027-01-15");
        collect("300.00", "2027-01-20", "TRX-77");
        assertEquals(List.of("Caja chica: null → null", "Caja general: null → null", "Tarjetas por liquidar: null → null"),
            balances(null, null));
        assertTrue(list(all()).balances().stream().allMatch(b -> b.opening() == null));

        startWith("Caja general", "1000.00", "2027-01-10");
        startWith("Caja chica", "50.00", "2027-01-15");
        assertEquals(List.of("Caja chica: 50.00 → 250.00", "Caja general: 1000.00 → 1170.00",
            "Tarjetas por liquidar: null → null"), balances(null, null));
        // The opening one is that of the start of day "from"; "to" is included. Caja chica started within the period.
        assertEquals(List.of("Caja chica: 50.00 → 250.00", "Caja general: 1100.00 → 870.00",
            "Tarjetas por liquidar: null → null"), balances("2027-01-12", "2027-01-15"));
        // Before the opening balance it is unknown how much there was.
        assertEquals(List.of("Caja chica: null → null", "Caja general: 1000.00 → 1070.00",
            "Tarjetas por liquidar: null → null"), balances("2027-01-01", "2027-01-14"));
        assertEquals(List.of("Caja chica: 250.00 → 250.00", "Caja general: 1170.00 → 1170.00",
            "Tarjetas por liquidar: null → null"), balances("2027-01-21", null));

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
        return service.attach(new AttachSupportCommand(10, id, name, "application/pdf", content), ACTOR, "Ana");
    }

    @Test
    void aVoidedMovementStaysListedButCountsNowhere() {
        startWith("Caja general", "1000.00", "2027-01-10");
        startWith("Caja chica", "0.00", "2027-01-10");
        register(MovementType.INCOME, "Otros ingresos", "Correcto", "100.00", "2027-01-12");
        var wrong = register(MovementType.EXPENSE, "Otros egresos", "Equivocado", "30.00", "2027-01-12");
        var transfer = register(MovementType.INTERNAL_TRANSFER, null, "Reposición", "200.00", "2027-01-15");
        assertEquals(List.of("Caja chica: 0.00 → 200.00", "Caja general: 1000.00 → 870.00",
            "Tarjetas por liquidar: null → null"), balances(null, null));

        var voided = voidIt(wrong.getId());
        assertTrue(voided.isVoided());
        assertEquals("Importe equivocado", voided.getVoidReason());
        assertEquals("Ana", voided.getVoidedByName());
        assertEquals("Carla", voided.getCreatedByName());
        voidIt(transfer.getId());

        assertEquals(List.of("Caja chica: 0.00 → 0.00", "Caja general: 1000.00 → 1100.00",
            "Tarjetas por liquidar: null → null"), balances(null, null));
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
        var collection = service.list(all(), m -> m).page().items().getFirst();
        assertFails(ErrorCode.INVALID_ARGUMENT, () -> voidIt(collection.getId()));
        assertFails(ErrorCode.INVALID_ARGUMENT, () -> attach(collection.getId(), "a.pdf", PDF));
        assertFails(ErrorCode.NOT_FOUND, () -> voidIt(UUID.randomUUID()));
        var mine = register(MovementType.INCOME, "Otros ingresos", "Mío", "1.00", "2027-01-12");
        assertFails(ErrorCode.NOT_FOUND,
            () -> service.voidMovement(new VoidMovementCommand(11, mine.getId(), "x"), ACTOR, "Ana"));
    }

    @Test
    void keepsOneSupportThatCanBeReplacedAndSurvivesTheVoid() {
        var id = register(MovementType.INCOME, "Otros ingresos", "Con soporte", "1.00", "2027-01-12").getId();
        assertFails(ErrorCode.NOT_FOUND, () -> service.support(10, id));
        attach(id, "borrador.pdf", PDF);
        byte[] large = java.util.Arrays.copyOf(PDF, 5 * 1024 * 1024);
        var movement = attach(id, "Recibo ñ.pdf", large);
        assertEquals("Recibo ñ.pdf", movement.getSupportName());
        assertEquals(large.length, movement.getSupportSize());
        assertEquals("Ana", movement.getSupportUploadedByName());
        voidIt(id);
        assertArrayEquals(large, service.support(10, id).getContent());
        assertFails(ErrorCode.NOT_FOUND, () -> service.support(11, id));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM movement_supports", Integer.class));
    }

    @Test
    void exportsTheWholeFilterWithVoidedOnesMarked() {
        register(MovementType.INCOME, "Otros ingresos", "=SUMA(A1); \"x\"", "1234.50", "2027-01-12");
        voidIt(register(MovementType.INTERNAL_TRANSFER, null, "Reposición", "200.00", "2027-01-13").getId());
        String csv = service.export(all(), movements -> new String(com.sanigest.billing.mappers.MovementCsv.of(movements),
            java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(String.join("\r\n",
            "\uFEFF\"Referencia\";\"Fecha\";\"Concepto\";\"Categoría\";\"Tipo\";\"Origen\";\"Medio\";\"Importe\";\"Cuenta\";"
                + "\"Cuenta de destino\";\"Estado\"",
            "\"MOV-000002\";\"2027-01-13\";\"Reposición\";\"\";\"Transferencia interna\";\"Manual\";\"\";\"200.00\";"
                + "\"Caja general\";\"Caja chica\";\"Anulado\"",
            "\"MOV-000001\";\"2027-01-12\";\"'=SUMA(A1); \"\"x\"\"\";\"Otros ingresos\";\"Ingreso\";\"Manual\";\"Efectivo\";"
                + "\"1234.50\";\"Caja general\";\"\";\"Vigente\""), csv);

        jdbc.update("INSERT INTO manual_movements (id, company_id, number, type, movement_date, category, concept, method, "
            + "account_id, amount, idempotency_key, created_by, created_by_name, created_at) SELECT gen_random_uuid(), 10, "
            + "'X-' || n, 'INCOME', '2027-01-01', 'Otros ingresos', 'x', 'CASH', ?, 1, gen_random_uuid(), "
            + "gen_random_uuid(), 'x', now() FROM generate_series(1, 4999) n", accountId("Caja general"));
        var error = assertThrows(ServiceException.class, () -> service.export(all(), List::size));
        assertEquals("Hay 5,001 movimientos y el máximo para exportar es 5,000. Acota el período.", error.getMessage());
        assertEquals(5000, service.export(query("", null, MovementType.INCOME, null, null), List::size).intValue());
    }

    @Test
    void balancesIncludeCashSalesAndPurchasesOfTheirAccount() {
        var sale = cashSale(new CashPayment(PaymentMethod.CARD, accountId("Tarjetas por liquidar"), "V-1"));
        receive(cashPurchase(SupplierPaymentRegisteredEvent.Method.CASH, accountId("Caja chica")), 1);
        receive(cashPurchase(null, null), 2);
        startWith("Tarjetas por liquidar", "0.00", sale.getIssueDate().toString());
        startWith("Caja chica", "10.00", "2027-01-21");
        // Without an account it counts in none. A balance may be negative.
        assertEquals(List.of("Caja chica: 10.00 → -70.00", "Caja general: null → null",
            "Tarjetas por liquidar: 0.00 → " + sale.getTotal()), balances(null, null));
    }

    @Test
    void theStartingBalanceCanBeCorrectedButNotDatedInTheFuture() {
        startWith("Caja general", "10.00", "2027-01-10");
        startWith("Caja general", "20.00", "2027-01-11");
        var account = accounts.list(10).stream().filter(a -> a.getName().equals("Caja general")).findFirst().orElseThrow();
        assertEquals(new BigDecimal("20.00"), account.getStartingBalance());
        assertEquals(LocalDate.parse("2027-01-11"), account.getStartingDate());

        assertFails(ErrorCode.INVALID_ARGUMENT, () -> startWith("Caja general", "1.00", "2027-01-26"));
        assertFails(ErrorCode.NOT_FOUND, () -> accounts.startWith(
            new StartingBalanceCommand(11, account.getId(), BigDecimal.TEN, TODAY), TODAY));
        // Renaming it does not erase it.
        accounts.update(new SaveMoneyAccountCommand(10, account.getId(), "Caja 1", MoneyAccountType.CASH, true));
        assertTrue(balances(null, null).contains("Caja 1: 20.00 → 20.00"));
    }

    @Test
    void renamingAnAccountShowsInItsMovements() {
        var movement = register(MovementType.INCOME, "Otros ingresos", "Venta", "10.00", "2027-01-20");
        accounts.update(new SaveMoneyAccountCommand(10, movement.getAccountId(), "Caja principal",
            MoneyAccountType.CASH, true));
        assertEquals("Caja principal", service.get(10, movement.getId()).getAccountName());
    }

    /** How an environment that already had movements with the fixed list's accounts starts. */
    @Test
    void migratesTheFixedListOfAccounts() {
        var transfer = register(MovementType.INTERNAL_TRANSFER, null, "Reposición", "50.00", "2027-01-20");
        var income = register(MovementType.INCOME, "Otros ingresos", "Intereses", "5.00", "2027-01-20");
        for (String sql : List.of("ALTER TABLE manual_movements DROP CONSTRAINT ck_manual_movements_type",
                "ALTER TABLE manual_movements ALTER COLUMN account_id DROP NOT NULL",
                "ALTER TABLE manual_movements ADD COLUMN account VARCHAR(30)",
                "ALTER TABLE manual_movements ADD COLUMN destination_account VARCHAR(30)",
                "UPDATE manual_movements SET account_id = NULL, destination_account_id = NULL, account = 'BANRESERVAS'",
                "UPDATE manual_movements SET account = 'GENERAL_CASH', destination_account = 'PETTY_CASH' "
                    + "WHERE type = 'INTERNAL_TRANSFER'",
                "DELETE FROM money_accounts")) {
            jdbc.execute(sql);
        }
        var script = new ResourceDatabasePopulator(new ClassPathResource("db/movements.sql"));
        script.execute(dataSource);
        script.execute(dataSource);

        assertEquals("Banreservas", service.get(10, income.getId()).getAccountName());
        assertEquals("Caja general", service.get(10, transfer.getId()).getAccountName());
        assertEquals("Caja chica", service.get(10, transfer.getId()).getDestinationAccountName());
        assertEquals(5, accounts.list(10).size());
    }

    @Test
    void supplierPaymentsAreDeduplicatedAndInvalidMessagesQuarantined() {
        var event = paid(UUID.randomUUID(), "PAG-000001", "120.00", "2027-01-21", PurchaseRecordedEvent.Type.PURCHASE,
            null);
        receive(event, 1);
        receive(event, 2);
        assertEquals(1, list(all()).page().totalElements());
        assertEquals(List.of("Compras de mercancía"), list(all()).summary().categories());

        receive("{", null, 3);
        receive(JSON.writeValueAsString(event), UUID.randomUUID().toString(), 4);
        receive("{", null, 3);
        assertEquals(List.of("INVALID_PAYLOAD", "EVENT_ID_MISMATCH"), jdbc.queryForList(
            "SELECT reason FROM rejected_movement_messages ORDER BY kafka_offset", String.class));
    }
}
