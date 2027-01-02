package com.sanigest.purchasing.service;

import static com.sanigest.purchasing.support.PurchaseCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierNoteRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.config.PostgreSqlTestConfig;
import com.sanigest.purchasing.dtos.command.CashPayment;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseLineCommand;
import com.sanigest.purchasing.dtos.command.ReceptionLineCommand;
import com.sanigest.purchasing.dtos.command.RegisterReceptionCommand;
import com.sanigest.purchasing.dtos.command.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.dtos.command.RegisterSupplierPaymentCommand;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.embeddable.AddedTaxes;
import com.sanigest.purchasing.entity.embeddable.PurchaseTaxes;
import com.sanigest.purchasing.enums.category.AssetCategory;
import com.sanigest.purchasing.enums.status.PaymentStatus;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.status.ReceptionStatus;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.enums.type.SupplierNoteKind;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;
import com.sanigest.purchasing.exceptions.SupplierNoteErrors;
import com.sanigest.purchasing.repository.PurchaseReceptionRepository;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierNoteRepository;
import com.sanigest.purchasing.repository.SupplierPaymentRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.support.SupplierCommands;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** Supplier notes in a real PostgreSQL: balance, money, returned goods and events. The model purchase adds up to 212.40. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class SupplierNoteServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate TODAY = DATE.plusDays(20);
    private static final CashPayment NO_MONEY = new CashPayment(null, null, null);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private PurchaseService purchases;
    @Autowired private PayableService payables;
    @Autowired private SupplierNoteService service;
    @Autowired private ReceptionService receptions;
    @Autowired private PurchaseReceptionRepository receptionRepository;
    @Autowired private SupplierNoteRepository repository;
    @Autowired private PurchaseRepository purchaseRepository;
    @Autowired private SupplierPaymentRepository paymentRepository;
    @Autowired private SupplierRepository suppliers;
    @Autowired private JdbcTemplate jdbc;

    private UUID supplier;

    @BeforeEach
    void clean() {
        reset();
        supplier = suppliers.save(com.sanigest.purchasing.entity.Supplier.create(SupplierCommands.cash(10, null),
            ACTOR)).getId();
    }

    /** Notes, payments and receptions have an FK to purchases: they are deleted before them, and also at the end. */
    @AfterEach
    void reset() {
        repository.deleteAll();
        receptionRepository.deleteAll();
        paymentRepository.deleteAll();
        purchaseRepository.deleteAll();
        suppliers.deleteAll();
        for (String table : List.of("purchase_sequences", "supplier_payment_sequences", "supplier_note_sequences",
                "purchase_reception_sequences")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("TRUNCATE outbox_events");
    }

    private Purchase create(PurchaseCommand values) {
        return purchases.create(new CreatePurchaseCommand(values, UUID.randomUUID()), Map.of(PRODUCT, new CatalogProduct("Papel bond carta", true, true)),
            ACTOR);
    }

    private Purchase registered(PaymentCondition condition) {
        return create(purchase(10, supplier, PurchaseStatus.REGISTERED, condition, ReceptionStatus.COMPLETE));
    }

    private Purchase reload(Purchase purchase) {
        return purchases.get(purchase.getCompanyId(), purchase.getId());
    }

    private RegisterSupplierNoteCommand note(Purchase purchase, SupplierNoteKind kind, String ncf, String goods,
        String itbis,
            CashPayment settlement, ReceptionLineCommand... returned) {
        return note(purchase, kind, ncf, goods, itbis, AddedTaxes.NONE, settlement, returned);
    }

    private RegisterSupplierNoteCommand note(Purchase purchase, SupplierNoteKind kind, String ncf, String goods,
        String itbis,
            AddedTaxes taxes, CashPayment settlement, ReceptionLineCommand... returned) {
        return new RegisterSupplierNoteCommand(purchase.getCompanyId(), purchase.getId(), reload(purchase).getVersion(),
            kind, ncf,
            DATE.plusDays(5), "Mercancía dañada", new BigDecimal(goods), new BigDecimal("0.00"), new BigDecimal(itbis),
            taxes, List.of(returned), settlement, UUID.randomUUID(), null, false);
    }

    private static AddedTaxes taxes(String selective, String other, String tip) {
        return new AddedTaxes(new BigDecimal(selective), new BigDecimal(other), new BigDecimal(tip));
    }

    private com.sanigest.purchasing.entity.SupplierNote register(RegisterSupplierNoteCommand command) {
        return service.register(command, ACTOR, "Carla Contable", TODAY);
    }

    private String rejected(RegisterSupplierNoteCommand command) {
        var error = assertThrows(ServiceException.class, () -> register(command));
        assertEquals(ErrorCode.INVALID_ARGUMENT, error.getCode());
        return error.getMessage();
    }

    private void pay(Purchase purchase, String amount) {
        payables.register(new RegisterSupplierPaymentCommand(10, purchase.getId(), new BigDecimal(amount),
            DATE.plusDays(2),
            SupplierPaymentMethod.CASH, ACCOUNT, null, null, reload(purchase).getVersion(), UUID.randomUUID()),
            EnumSet.allOf(PurchaseType.class), ACTOR, "Carla Contable", TODAY);
    }

    private <T> List<T> events(String eventType, Class<T> type) {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE event_type = ? ORDER BY created_at",
            String.class, eventType).stream().map(json -> JSON.readValue(json, type)).toList();
    }

    private List<SupplierPaymentRegisteredEvent> settlements() {
        return events(SupplierPaymentRegisteredEvent.NOTE_EVENT_TYPE, SupplierPaymentRegisteredEvent.class);
    }

    private static void assertMoney(String expected, BigDecimal actual) {
        assertEquals(new BigDecimal(expected), actual);
    }

    @Test
    void aCreditNoteLowersTheBalanceAndMovesNoMoney() {
        var purchase = registered(PaymentCondition.CREDIT);
        var note = register(note(purchase, SupplierNoteKind.CREDIT, "B0400000001", "50.00", "9.00", NO_MONEY));

        assertEquals("NPR-000001", note.getNumber());
        assertMoney("59.00", note.getTotal());
        assertMoney("0.00", note.getSettled());
        var after = reload(purchase);
        assertMoney("212.40", after.getTotal());
        assertMoney("59.00", after.getCredited());
        assertMoney("153.40", after.getNetTotal());
        assertMoney("153.40", after.getBalance());
        assertEquals(PaymentStatus.PENDING, after.getPaymentStatus());
        assertTrue(settlements().isEmpty());

        var recorded = events(SupplierNoteRecordedEvent.EVENT_TYPE, SupplierNoteRecordedEvent.class).getFirst();
        assertEquals("50.00", recorded.data().net());
        assertEquals(SupplierNoteRecordedEvent.Kind.CREDIT, recorded.data().kind());
        assertEquals(PurchaseRecordedEvent.Type.PURCHASE, recorded.data().purchaseType());
        assertEquals("9.00", recorded.data().itbisDeductible());
        assertFalse(recorded.data().goodsReturned());
        assertNull(recorded.data().assetCategory());

        // The rest is paid as always, and the purchase ends up paid.
        pay(purchase, "153.40");
        assertEquals(PaymentStatus.PAID, reload(purchase).getPaymentStatus());
    }

    @Test
    void whatWasAlreadyPaidComesBackAsMoney() {
        var purchase = registered(PaymentCondition.CREDIT);
        pay(purchase, "200.00");
        var settlement = new CashPayment(SupplierPaymentMethod.TRANSFER, ACCOUNT, "TRX-9");
        var command = note(purchase, SupplierNoteKind.CREDIT, "E340000000001", "50.00", "9.00", NO_MONEY);
        assertEquals("paymentAccount: requiredNoteMovesMoney; paymentMethod: requiredNoteMovesMoney", rejected(command));
        assertMoney("12.40", reload(purchase).getBalance());

        var note = register(note(purchase, SupplierNoteKind.CREDIT, "E340000000001", "50.00", "9.00", settlement));
        assertMoney("46.60", note.getSettled());
        var after = reload(purchase);
        assertMoney("0.00", after.getBalance());
        assertEquals(PaymentStatus.PAID, after.getPaymentStatus());

        var money = settlements().getFirst().data();
        assertEquals("NPR-000001", money.number());
        assertEquals("46.60", money.amount());
        assertEquals(List.of("0.00", "0.00", "46.60"), List.of(money.isrWithheld(), money.itbisWithheld(), money.gross()));
        assertEquals(SupplierPaymentRegisteredEvent.NoteKind.CREDIT, money.noteKind());
        assertEquals(note.getId(), money.paymentId());
        assertEquals(ACCOUNT, money.accountId());
    }

    @Test
    void aDebitNoteRaisesTheDebtOnCreditAndIsPaidOnTheSpotInCash() {
        var credit = registered(PaymentCondition.CREDIT);
        assertTrue(rejected(note(credit, SupplierNoteKind.DEBIT, "B0300000001", "10.00", "1.80", PAID))
            .contains("paymentMethod: supplierNoteNoMoney"));
        register(note(credit, SupplierNoteKind.DEBIT, "B0300000001", "10.00", "1.80", NO_MONEY));
        assertMoney("224.20", reload(credit).getBalance());
        assertEquals(PaymentStatus.PENDING, reload(credit).getPaymentStatus());

        var cash = registered(PaymentCondition.CASH);
        var note = register(note(cash, SupplierNoteKind.DEBIT, "B0300000002", "10.00", "1.80", PAID));
        assertMoney("11.80", note.getSettled());
        assertMoney("0.00", reload(cash).getBalance());
        assertMoney("224.20", reload(cash).getNetTotal());
        assertEquals(SupplierPaymentRegisteredEvent.NoteKind.DEBIT, settlements().getFirst().data().noteKind());
    }

    @Test
    void returnedGoodsLeaveTheStockUpToWhatWasReceived() {
        var purchase = registered(PaymentCondition.CREDIT);
        assertMoney("2.0000", service.list(10, purchase.getId()).returnable().getFirst().quantity().setScale(4));
        jdbc.update("TRUNCATE outbox_events");

        var note = register(note(purchase, SupplierNoteKind.CREDIT, "B0400000001", "50.00", "9.00", NO_MONEY,
            new ReceptionLineCommand(PRODUCT, new BigDecimal("1.5"))).withStock(PRODUCT, true));
        assertEquals(PRODUCT, note.getWarehouseId());
        assertTrue(events(SupplierNoteRecordedEvent.EVENT_TYPE, SupplierNoteRecordedEvent.class).getFirst().data().goodsReturned());
        var movement = events(StockMovementEvent.EVENT_TYPE, StockMovementEvent.class).getFirst();
        assertEquals(StockMovementEvent.Direction.OUT, movement.direction());
        assertEquals(PRODUCT, movement.lines().getFirst().warehouseId());
        assertEquals(purchase.getId(), movement.source().documentId());
        assertEquals(note.getId(), movement.partId());
        assertEquals(note.getNumber(), movement.partNumber());
        assertEquals(note.getNoteDate(), movement.documentDate());
        assertNull(movement.lines().getFirst().cost());
        assertEquals(0, movement.lines().getFirst().quantity().compareTo(new BigDecimal("1.5")));

        var read = service.list(10, purchase.getId());
        assertEquals("Papel bond carta", read.notes().getFirst().getReturned().getFirst().getProductName());
        assertEquals(note.getId(), read.notes().getFirst().getId());
        assertEquals(0, read.returnable().getFirst().quantity().compareTo(new BigDecimal("0.5")));
        assertEquals("returned[0].quantity: supplierNoteOverReceived(quantity=0.5)", rejected(note(purchase,
            SupplierNoteKind.CREDIT, "B0400000002", "10.00", "1.80", NO_MONEY,
            new ReceptionLineCommand(PRODUCT, BigDecimal.ONE))));
        assertEquals("returned[0].productId: supplierNoteNotReceived", rejected(note(purchase,
            SupplierNoteKind.CREDIT, "B0400000002", "10.00", "1.80", NO_MONEY,
            new ReceptionLineCommand(UUID.randomUUID(), BigDecimal.ONE))));
    }

    @Test
    void theSerialsReturnedAreThoseReceivedAndOnlyOnce() {
        var purchase = create(purchase(10, supplier, PurchaseStatus.REGISTERED, PaymentCondition.CREDIT, ReceptionStatus.PENDING));
        receptions.register(new RegisterReceptionCommand(10, purchase.getId(), DATE.plusDays(1), null,
            List.of(serials("2", "S1", "S2")), purchase.getVersion(), UUID.randomUUID(), null), ACTOR, "Luis", DATE.plusDays(1));
        assertEquals(List.of("S1", "S2"), service.list(10, purchase.getId()).returnable().getFirst().serials());

        assertEquals("returned[0].serials: serialsMustMatch(quantity=1)", rejectedReturn(purchase, serials("1")));
        assertEquals("returned[0].serials: serialNotInDocument(serial=S9)", rejectedReturn(purchase, serials("1", "S9")));
        jdbc.update("TRUNCATE outbox_events");
        var note = register(note(purchase, SupplierNoteKind.CREDIT, "B0400000001", "50.00", "9.00", NO_MONEY, serials("1", "S1"))
            .withStock(PRODUCT, false));

        assertEquals(List.of("S1"), note.getReturned().getFirst().getSerials());
        assertEquals(List.of("S1"), events(StockMovementEvent.EVENT_TYPE, StockMovementEvent.class).getFirst()
            .lines().getFirst().lots().stream().map(StockMovementEvent.Lot::lot).toList());
        assertEquals(List.of("S2"), service.list(10, purchase.getId()).returnable().getFirst().serials());
        assertEquals("returned[0].serials: serialNotInDocument(serial=S1)", rejectedReturn(purchase, serials("1", "S1")));

        var plain = registered(PaymentCondition.CREDIT);
        assertEquals("returned[0].serials: serialNotTracked", rejectedReturn(plain, serials("1", "S1")));
    }

    private String rejectedReturn(Purchase purchase, ReceptionLineCommand returned) {
        return rejected(note(purchase, SupplierNoteKind.CREDIT, "B0400000009", "10.00", "1.80", NO_MONEY, returned));
    }

    private static ReceptionLineCommand serials(String quantity, String... serials) {
        return new ReceptionLineCommand(PRODUCT, new BigDecimal(quantity), null, null, List.of(serials));
    }

    @Test
    void aNoteNeverExceedsWhatIsLeftNorRepeatsItsNcf() {
        var purchase = registered(PaymentCondition.CREDIT);
        assertEquals("goodsAmount: supplierNoteOverTotal(amount=212.40)",
            rejected(note(purchase, SupplierNoteKind.CREDIT, "B0400000001", "190.00", "30.00", NO_MONEY)));
        assertEquals("itbis: supplierNoteOverItbis(amount=32.40)",
            rejected(note(purchase, SupplierNoteKind.CREDIT, "B0400000001", "179.00", "32.90", NO_MONEY)));
        register(note(purchase, SupplierNoteKind.CREDIT, "B0400000001", "100.00", "18.00", NO_MONEY));
        assertEquals("ncf: ncfRepeatedInNote(number=NPR-000001)",
            rejected(note(purchase, SupplierNoteKind.CREDIT, "B0400000001", "10.00", "1.80", NO_MONEY)));
        assertEquals("goodsAmount: supplierNoteOverTotal(amount=94.40)",
            rejected(note(purchase, SupplierNoteKind.CREDIT, "B0400000002", "100.00", "0.00", NO_MONEY)));
        register(note(purchase, SupplierNoteKind.CREDIT, "B0400000002", "80.00", "14.40", NO_MONEY));
        assertMoney("0.00", reload(purchase).getNetTotal());
        assertEquals(PaymentStatus.PAID, reload(purchase).getPaymentStatus());
    }

    /** Half of the ITBIS of the invoice was taken to cost: the note returns the same half. */
    @Test
    void theNoteOfAnAssetSaysItsCategoryAndTheItbisThatIsNoLongerRecovered() {
        var base = purchase(10, supplier, PurchaseStatus.REGISTERED, PaymentCondition.CREDIT);
        var asset = create(new PurchaseCommand(10, PurchaseType.ASSET, supplier, DATE, null, base.receiptType(), base.ncf(),
            base.paymentCondition(), base.dueDate(), null, base.status(), List.of(new PurchaseLineCommand(null, "Escritorio",
                BigDecimal.ONE, new BigDecimal("500.00"), BigDecimal.ZERO, new BigDecimal("18"))), null, null,
            AssetCategory.FURNITURE, null, null, null, null, null,
            new PurchaseTaxes(null, null, null, new BigDecimal("45.00"), null), null));
        register(note(asset, SupplierNoteKind.CREDIT, "B0400000001", "100.00", "18.00", NO_MONEY));

        var note = events(SupplierNoteRecordedEvent.EVENT_TYPE, SupplierNoteRecordedEvent.class).getFirst().data();
        assertEquals("FURNITURE", note.assetCategory());
        assertEquals("9.00", note.itbisDeductible());
        assertEquals("9.00", note.extraCost());
    }

    /** They go apart from the amount but inside the total, and a credit one does not return more than what the purchase carried. */
    @Test
    void theAddedTaxesAreInTheTotalUpToWhatIsLeftOfEach() {
        var command = purchase(10, supplier, PurchaseStatus.REGISTERED, PaymentCondition.CREDIT,
            ReceptionStatus.COMPLETE);
        var purchase = create(new PurchaseCommand(command.companyId(), command.type(), command.supplierId(),
            command.documentDate(),
            command.supplierInvoiceNumber(), command.receiptType(), command.ncf(), command.paymentCondition(),
            command.dueDate(), command.notes(), command.status(),
            command.lines(), command.receptionStatus(), command.warehouse(), command.assetCategory(), command.expense(),
            command.cashPayment(), command.costType(),
            command.servicesAmount(), command.withholding(),
            new PurchaseTaxes(new BigDecimal("18.00"), new BigDecimal("3.60"),
                BigDecimal.ZERO, null, null), null));
        assertMoney("234.00", purchase.getTotal());

        var note = register(note(purchase, SupplierNoteKind.CREDIT, "B0400000001", "100.00", "18.00",
            taxes("10", "2", "0"), NO_MONEY));
        assertMoney("130.00", note.getTotal());
        assertMoney("104.00", reload(purchase).getBalance());
        var read = service.list(10, purchase.getId()).notes().getFirst();
        assertMoney("10.00", read.getTaxes().selectiveTax());
        // The reports subtract the same as when they were inside the amount.
        assertEquals("12.00", events(SupplierNoteRecordedEvent.EVENT_TYPE, SupplierNoteRecordedEvent.class).getFirst()
            .data().extraCost());

        assertEquals("taxes.legalTip: " + SupplierNoteErrors.OVER_TAX.formatted("0.00") + "; taxes.selectiveTax: "
            + SupplierNoteErrors.OVER_TAX.formatted("8.00"), rejected(note(purchase, SupplierNoteKind.CREDIT, "B0400000002",
                "10.00", "1.80", taxes("8.01", "1.60", "1"), NO_MONEY)));
        // A debit one may carry what the invoice did not have, and leaves more to be returned.
        register(note(purchase, SupplierNoteKind.DEBIT, "B0300000001", "10.00", "1.80", taxes("0", "0", "1.00"), NO_MONEY));
        register(note(purchase, SupplierNoteKind.CREDIT, "B0400000002", "90.00", "16.20", taxes("8", "1.60", "1"), NO_MONEY));
        assertMoney("0.00", reload(purchase).getNetTotal());
    }

    @Test
    void theSameKeyRegistersOnceAndAStaleVersionConflicts() {
        var purchase = registered(PaymentCondition.CREDIT);
        var command = note(purchase, SupplierNoteKind.CREDIT, "B0400000001", "50.00", "9.00", NO_MONEY);
        assertEquals(register(command).getId(), register(command).getId());
        assertEquals(1, repository.count());

        var stale = new RegisterSupplierNoteCommand(10, purchase.getId(), command.purchaseVersion(),
            SupplierNoteKind.CREDIT, "B0400000002", DATE, "Otra", BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.ZERO,
            AddedTaxes.NONE, List.of(), NO_MONEY, UUID.randomUUID(), null, false);
        assertEquals(ErrorCode.ALREADY_EXISTS,
            assertThrows(ServiceException.class, () -> register(stale)).getCode());
    }

    @Test
    void onlyARegisteredDocumentWithNcfAdmitsNotes() {
        var draft = create(purchase(10, supplier, PurchaseStatus.DRAFT, PaymentCondition.CREDIT));
        assertEquals(SupplierNoteErrors.DRAFT,
            rejected(note(draft, SupplierNoteKind.CREDIT, "B0400000001", "1.00", "0.00", NO_MONEY)));
        var expense = create(expense(10, supplier, PurchaseStatus.REGISTERED));
        assertEquals(SupplierNoteErrors.WITHOUT_NCF,
            rejected(note(expense, SupplierNoteKind.CREDIT, "B0400000001", "1.00", "0.00", PAID)));
        var purchase = registered(PaymentCondition.CREDIT);
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(ServiceException.class,
            () -> service.list(11, purchase.getId())).getCode());
        var early = note(purchase, SupplierNoteKind.CREDIT, "B0400000001", "1.00", "0.00", NO_MONEY);
        assertTrue(assertThrows(ServiceException.class, () -> service.register(early, ACTOR, "Carla", DATE))
            .getMessage().startsWith("noteDate: "));
    }
}
