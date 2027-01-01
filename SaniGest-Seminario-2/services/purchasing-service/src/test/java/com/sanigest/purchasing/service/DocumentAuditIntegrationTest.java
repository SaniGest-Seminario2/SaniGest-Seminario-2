package com.sanigest.purchasing.service;

import static com.sanigest.purchasing.support.PurchaseCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.audit.event.DocumentAuditedEvent;
import com.sanigest.purchasing.config.PostgreSqlTestConfig;
import com.sanigest.purchasing.dtos.command.CashPayment;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.OpeningPayable;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseLineCommand;
import com.sanigest.purchasing.dtos.command.ReceptionLineCommand;
import com.sanigest.purchasing.dtos.command.RegisterReceptionCommand;
import com.sanigest.purchasing.dtos.command.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.dtos.command.RegisterSupplierPaymentCommand;
import com.sanigest.purchasing.dtos.command.UpdatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.UpdateSupplierCommand;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.entity.embeddable.AddedTaxes;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.enums.type.SupplierNoteKind;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;
import com.sanigest.purchasing.support.SupplierCommands;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

/** What each operation of purchases and payments leaves in the outbox for the company's audit log. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class DocumentAuditIntegrationTest {

    private static final UUID CREATOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID EDITOR = UUID.fromString("5a0d3c1e-7b42-4f6a-9e18-2c4d6e8f0a1b");
    private static final Map<UUID, CatalogProduct> PRODUCTS = Map.of(PRODUCT, new CatalogProduct("Papel", true, true));
    private static final Set<PurchaseType> ALL = EnumSet.allOf(PurchaseType.class);
    private static final LocalDate TODAY = DATE.plusDays(20);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private PurchaseService purchases;
    @Autowired private SupplierService suppliers;
    @Autowired private PayableService payables;
    @Autowired private OpeningPayableService openings;
    @Autowired private SupplierNoteService notes;
    @Autowired private ReceptionService receptions;
    @Autowired private JdbcTemplate jdbc;

    private Supplier supplier;

    @BeforeEach
    void createSupplier() {
        clean();
        supplier = suppliers.create(SupplierCommands.cash(10, SupplierCommands.RNC), CREATOR);
    }

    @AfterEach
    void clean() {
        // With CASCADE, their lines and what points to them.
        jdbc.update("""
            TRUNCATE suppliers, purchases, purchase_sequences, supplier_payment_sequences, supplier_note_sequences,
                purchase_reception_sequences, outbox_events CASCADE""");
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

    private Purchase create(PurchaseCommand values) {
        return purchases.create(new CreatePurchaseCommand(values, UUID.randomUUID()), PRODUCTS, CREATOR);
    }

    private Purchase credit() {
        return create(purchase(10, supplier.getId(), PurchaseStatus.REGISTERED, PaymentCondition.CREDIT));
    }

    private static PurchaseCommand withLines(PurchaseCommand values, PurchaseStatus status, PurchaseLineCommand... lines) {
        return new PurchaseCommand(values.companyId(), values.type(), values.supplierId(), values.documentDate(),
            values.supplierInvoiceNumber(), values.receiptType(), values.ncf(), values.paymentCondition(), values.dueDate(),
            values.notes(), status, List.of(lines), values.receptionStatus(), values.warehouse(), values.assetCategory(),
            values.expense(), values.cashPayment(), values.costType(), values.servicesAmount());
    }

    private static PurchaseLineCommand line(UUID product, String description, String unitCost) {
        return new PurchaseLineCommand(product, description, new BigDecimal("2"), new BigDecimal(unitCost), new BigDecimal("10"),
            new BigDecimal("18"));
    }

    private RegisterSupplierNoteCommand note(Purchase purchase, SupplierNoteKind kind, String ncf) {
        return new RegisterSupplierNoteCommand(10, purchase.getId(), purchases.get(10, purchase.getId()).getVersion(), kind, ncf,
            DATE.plusDays(5), "Mercancía dañada", new BigDecimal("50.00"), new BigDecimal("0.00"), new BigDecimal("9.00"),
            AddedTaxes.NONE, List.of(), new CashPayment(null, null, null), UUID.randomUUID(), null, false);
    }

    @Test
    void editingADraftShowsWhoAndWhatChanged() {
        var base = purchase(10, supplier.getId(), PurchaseStatus.DRAFT, PaymentCondition.CREDIT);
        var draft = create(base);
        assertEquals("CREATED PURCHASE " + draft.getNumber(), recordedActions().getLast());
        assertEquals("null -> Papel | 2 x 100.00 | -10% | +18%", changesOf(last()).get("lines." + PRODUCT));

        var edited = purchases.update(new UpdatePurchaseCommand(draft.getId(), draft.getVersion(),
            withLines(base, PurchaseStatus.DRAFT, line(PRODUCT, null, "90.00"))), PRODUCTS, EDITOR);
        assertEquals(EDITOR, last().actorUserId());
        assertEquals(Map.of("subtotal", "200.00 -> 180.00", "discount", "20.00 -> 18.00", "itbis", "32.40 -> 29.16",
            "total", "212.40 -> 191.16",
            "lines." + PRODUCT, "Papel | 2 x 100.00 | -10% | +18% -> Papel | 2 x 90.00 | -10% | +18%"), changesOf(last()));

        int before = recorded().size();
        var same = purchases.update(new UpdatePurchaseCommand(draft.getId(), edited.getVersion(),
            withLines(base, PurchaseStatus.DRAFT, line(PRODUCT, null, "90.00"))), PRODUCTS, EDITOR);
        assertEquals(before, recorded().size(), "saving without changes");

        purchases.update(new UpdatePurchaseCommand(draft.getId(), same.getVersion(),
            withLines(base, PurchaseStatus.REGISTERED, line(PRODUCT, null, "90.00"))), PRODUCTS, EDITOR);
        assertEquals("ISSUED PURCHASE " + draft.getNumber(), recordedActions().getLast());
        assertEquals("DRAFT -> REGISTERED", changesOf(last()).get("status"));
    }

    @Test
    void aLineWithoutAProductIsToldByItsDescription() {
        var base = asset(10, supplier.getId(), PurchaseStatus.DRAFT);
        var draft = create(base);
        purchases.update(new UpdatePurchaseCommand(draft.getId(), draft.getVersion(),
            withLines(base, PurchaseStatus.DRAFT, line(null, "Silla", "50.00"))), Map.of(), EDITOR);

        var changes = changesOf(last());
        assertEquals("Escritorio de oficina | 1 x 500.00 | +0% -> null", changes.get("lines.Escritorio de oficina"));
        assertEquals("null -> Silla | 2 x 50.00 | -10% | +18%", changes.get("lines.Silla"));
    }

    @Test
    void repeatingACreationRecordsItOnce() {
        var command = new CreatePurchaseCommand(expense(10, supplier.getId(), PurchaseStatus.REGISTERED), UUID.randomUUID());
        int before = recorded().size();
        purchases.create(command, Map.of(), CREATOR);
        purchases.create(command, Map.of(), CREATOR);
        assertEquals(before + 1, recorded().size());
        assertEquals(DocumentAuditedEvent.Action.ISSUED, last().action());
        assertEquals("null -> Electricidad de marzo", changesOf(last()).get("expenseConcept"));
    }

    @Test
    void aPaymentIsRecordedInThePaymentAndInThePurchase() {
        var purchase = credit();
        var payment = payables.register(new RegisterSupplierPaymentCommand(10, purchase.getId(), new BigDecimal("100.00"),
            DATE.plusDays(1), SupplierPaymentMethod.TRANSFER, ACCOUNT, "TRX-1", null, purchase.getVersion(), UUID.randomUUID()),
            ALL, EDITOR, "Carla", TODAY).payment();

        assertEquals(List.of("CREATED SUPPLIER_PAYMENT " + payment.getNumber(), "PAID PURCHASE " + purchase.getNumber()),
            recordedActions().subList(2, 4));
        assertEquals("null -> 100.00", changesOf(recorded().get(2)).get("amount"));
        assertEquals(EDITOR, last().actorUserId());
        assertEquals(Map.of("balance", "212.40 -> 112.40", "paymentStatus", "PENDING -> PARTIAL",
            "paymentNumber", "null -> " + payment.getNumber()), changesOf(last()));
    }

    @Test
    void aNoteIsRecordedInTheNoteAndInThePurchase() {
        var purchase = credit();
        var credit = notes.register(note(purchase, SupplierNoteKind.CREDIT, "B0400000001"), EDITOR, "Carla", TODAY);
        assertEquals(List.of("CREATED SUPPLIER_NOTE " + credit.getNumber(), "CREDITED PURCHASE " + purchase.getNumber()),
            recordedActions().subList(2, 4));
        assertEquals("Mercancía dañada", last().reason());
        assertEquals(Map.of("balance", "212.40 -> 153.40", "credited", "null -> 59.00",
            "supplierNoteNumber", "null -> " + credit.getNumber()), changesOf(last()));

        notes.register(note(purchase, SupplierNoteKind.DEBIT, "B0300000001"), EDITOR, "Carla", TODAY);
        assertEquals("UPDATED PURCHASE " + purchase.getNumber(), recordedActions().getLast(), "it owes more, not less");
        assertEquals("153.40 -> 212.40", changesOf(last()).get("balance"));
    }

    @Test
    void aReceptionIsAChangeOfThePurchase() {
        var purchase = credit();
        var reception = receptions.register(new RegisterReceptionCommand(10, purchase.getId(), DATE.plusDays(1), null,
            List.of(new ReceptionLineCommand(PRODUCT, new BigDecimal("2"))), purchase.getVersion(), UUID.randomUUID(), null),
            EDITOR, "Luis", TODAY).reception();

        assertEquals("UPDATED PURCHASE " + purchase.getNumber(), recordedActions().getLast());
        assertEquals(EDITOR, last().actorUserId());
        assertEquals(Map.of("receptionStatus", "PENDING -> COMPLETE", "receptionNumber", "null -> " + reception.getNumber(),
            "receptionDate", "null -> 2026-03-11", "received." + PRODUCT, "null -> Papel | 2"), changesOf(last()));
    }

    @Test
    void anOpeningBalanceIsRecordedWhenItIsCreatedAndDeleted() {
        var row = new OpeningPayable(SupplierCommands.RNC, null, PurchaseType.EXPENSE, "F-1", DATE, DATE.plusDays(30),
            new BigDecimal("1180.00"), new BigDecimal("180.00"));
        int before = recorded().size();
        openings.importAll(10, List.of(row), CREATOR, true);
        assertEquals(before, recorded().size(), "only checking");

        openings.importAll(10, List.of(row), CREATOR, false);
        assertEquals("CREATED PURCHASE F-1", recordedActions().getLast());
        openings.delete(10, UUID.fromString(last().documentId()), ALL, EDITOR);
        assertEquals("DELETED PURCHASE F-1", recordedActions().getLast());
        assertEquals(EDITOR, last().actorUserId());
        assertEquals("1180.00 -> null", changesOf(last()).get("total"));
    }

    @Test
    void changingASupplierHidesTheEmailAndThePhone() {
        assertEquals("CREATED SUPPLIER Distribuidora Sol SRL", recordedActions().getLast());
        suppliers.update(new UpdateSupplierCommand(supplier.getId(), supplier.getVersion(),
            SupplierCommands.cash(10, SupplierCommands.CEDULA)), EDITOR);
        assertEquals(Map.of("taxId", SupplierCommands.RNC + " -> " + SupplierCommands.CEDULA), changesOf(last()));
        assertEquals(EDITOR, last().actorUserId());

        assertEquals("null -> null", changesOf(recorded().getFirst()).get("email"));
        String stored = String.join("", jdbc.queryForList("SELECT payload::text FROM outbox_events", String.class));
        assertFalse(stored.contains("@") || stored.contains("809-555-1234"), stored);
    }
}
