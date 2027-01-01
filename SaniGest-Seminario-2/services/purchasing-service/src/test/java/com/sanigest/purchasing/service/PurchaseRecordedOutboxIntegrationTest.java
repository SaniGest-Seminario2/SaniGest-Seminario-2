package com.sanigest.purchasing.service;

import static com.sanigest.purchasing.support.PurchaseCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.purchasing.config.PostgreSqlTestConfig;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.UpdatePurchaseCommand;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.entity.embeddable.PurchaseTaxes;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.status.ReceptionStatus;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.support.SupplierCommands;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** Registering a purchasing document records in the outbox, in the same transaction, the purchase for analytics. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class PurchaseRecordedOutboxIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID CATEGORY = UUID.randomUUID();
    private static final Map<UUID, CatalogProduct> PRODUCTS = Map.of(PRODUCT,
        new CatalogProduct("Papel bond carta", true, true, false, false, CATEGORY));
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private PurchaseService service;
    @Autowired private PurchaseRepository repository;
    @Autowired private SupplierRepository suppliers;
    @Autowired private JdbcTemplate jdbc;

    private UUID supplier;

    @BeforeEach
    void clean() {
        repository.deleteAll();
        suppliers.deleteAll();
        jdbc.update("DELETE FROM purchase_sequences");
        jdbc.update("TRUNCATE outbox_events");
        supplier = suppliers.save(Supplier.create(SupplierCommands.cash(10, null), ACTOR)).getId();
    }

    @Test
    void everyRegisteredDocumentIsPublishedOnce() {
        var key = UUID.randomUUID();
        var partial = purchase(10, supplier, PurchaseStatus.REGISTERED, PaymentCondition.CASH, ReceptionStatus.PARTIAL);
        var purchase = service.create(new CreatePurchaseCommand(partial, key), PRODUCTS, ACTOR);
        service.create(new CreatePurchaseCommand(partial, key), PRODUCTS, ACTOR);
        service.create(new CreatePurchaseCommand(expense(10, supplier, PurchaseStatus.REGISTERED), UUID.randomUUID()),
            PRODUCTS, ACTOR);
        service.create(new CreatePurchaseCommand(asset(10, supplier, PurchaseStatus.REGISTERED), UUID.randomUUID()),
            PRODUCTS, ACTOR);

        var events = purchases().stream().map(PurchaseRecordedOutboxIntegrationTest::event).toList();
        assertEquals(3, events.size());

        var bought = byType(events, PurchaseRecordedEvent.Type.PURCHASE);
        assertEquals(purchase.getId(), bought.purchaseId());
        assertEquals(supplier, bought.supplierId());
        assertEquals(ACTOR, bought.createdBy());
        assertEquals(PurchaseRecordedEvent.ReceptionStatus.PARTIAL, bought.receptionStatus());
        assertEquals(1, bought.lines().size());
        assertEquals(PRODUCT, bought.lines().getFirst().productId());
        assertEquals("2", bought.lines().getFirst().quantity());
        assertEquals(CATEGORY, bought.lines().getFirst().categoryId());

        var expense = byType(events, PurchaseRecordedEvent.Type.EXPENSE);
        assertEquals("ELECTRICITY", expense.expenseCategory());
        assertTrue(expense.lines().isEmpty());
        assertEquals(List.of("180.00", "0.00", "0.00"),
            List.of(expense.itbisDeductible(), expense.itbisProportional(), expense.itbisToCost()));

        var asset = byType(events, PurchaseRecordedEvent.Type.ASSET);
        assertEquals("FURNITURE", asset.assetCategory());
        assertNull(asset.lines().getFirst().productId());
        assertNull(asset.lines().getFirst().categoryId());
    }

    /** Accounting credits what is recovered and takes the rest to the expense, without asking again. */
    @Test
    void anExpenseSaysWhatItsTaxesAreAndWhatIsRecovered() {
        var base = expense(10, supplier, PurchaseStatus.REGISTERED);
        service.create(new CreatePurchaseCommand(new PurchaseCommand(base.companyId(), base.type(), base.supplierId(),
            base.documentDate(), base.supplierInvoiceNumber(), base.receiptType(), base.ncf(), base.paymentCondition(),
            base.dueDate(), base.notes(), base.status(), base.lines(), base.receptionStatus(), base.warehouse(),
            base.assetCategory(), base.expense(), base.cashPayment(), base.costType(), base.servicesAmount(),
            base.withholding(), new PurchaseTaxes(new BigDecimal("10.00"), new BigDecimal("20.00"), new BigDecimal("100.00"),
                new BigDecimal("80.00"), new BigDecimal("30.00")), null), UUID.randomUUID()), PRODUCTS, ACTOR);

        var expense = event(purchases().getFirst()).data();
        assertEquals(List.of("100.00", "30.00", "80.00"),
            List.of(expense.itbisDeductible(), expense.itbisProportional(), expense.itbisToCost()));
        assertEquals(List.of("10.00", "20.00", "100.00"),
            List.of(expense.selectiveTax(), expense.otherTaxes(), expense.legalTip()));
        assertEquals("210.00", expense.extraCost());
        assertEquals("1310.00", expense.total());
    }

    @Test
    void draftRegistersNothingUntilItIsRegistered() {
        var draft = service.create(new CreatePurchaseCommand(purchase(10, supplier, PurchaseStatus.DRAFT,
            PaymentCondition.CASH, ReceptionStatus.COMPLETE), UUID.randomUUID()), PRODUCTS, ACTOR);
        assertTrue(purchases().isEmpty());

        service.update(new UpdatePurchaseCommand(draft.getId(), draft.getVersion(), purchase(10, supplier,
            PurchaseStatus.REGISTERED, PaymentCondition.CASH, ReceptionStatus.COMPLETE)), PRODUCTS, ACTOR);

        var rows = purchases();
        assertEquals(1, rows.size());
        assertEquals("10", rows.getFirst().get("partition_key"));
    }

    private static PurchaseRecordedEvent.Data byType(List<PurchaseRecordedEvent> events,
            PurchaseRecordedEvent.Type type) {
        return events.stream().map(PurchaseRecordedEvent::data).filter(data -> data.type() == type).findFirst()
            .orElseThrow();
    }

    private static PurchaseRecordedEvent event(Map<String, Object> row) {
        return JSON.readValue((String) row.get("payload"), PurchaseRecordedEvent.class);
    }

    private List<Map<String, Object>> purchases() {
        return jdbc.queryForList("SELECT partition_key, payload::text AS payload FROM outbox_events WHERE topic = ?",
            PurchaseRecordedEvent.DEFAULT_TOPIC);
    }
}
