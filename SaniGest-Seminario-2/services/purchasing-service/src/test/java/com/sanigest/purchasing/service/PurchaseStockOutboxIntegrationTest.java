package com.sanigest.purchasing.service;

import static com.sanigest.purchasing.support.PurchaseCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.purchasing.config.PostgreSqlTestConfig;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseLineCommand;
import com.sanigest.purchasing.dtos.command.UpdatePurchaseCommand;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;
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

/** Registering a received purchase records in the outbox, in the same transaction, its products coming in. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class PurchaseStockOutboxIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final Map<UUID, CatalogProduct> PRODUCTS = Map.of(PRODUCT, new CatalogProduct("Papel bond carta", true, true));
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
        supplier = suppliers.save(com.sanigest.purchasing.entity.Supplier.create(SupplierCommands.cash(10, null),
            ACTOR)).getId();
    }

    private PurchaseCommand received(PurchaseStatus status, ReceptionStatus reception) {
        return purchase(10, supplier, status, PaymentCondition.CASH, reception);
    }

    @Test
    void registeredAndFullyReceivedPurchaseRegistersOneInMovement() {
        var key = UUID.randomUUID();
        var purchase = service.create(new CreatePurchaseCommand(received(PurchaseStatus.REGISTERED,
            ReceptionStatus.COMPLETE), key), PRODUCTS, ACTOR);
        service.create(new CreatePurchaseCommand(received(PurchaseStatus.REGISTERED, ReceptionStatus.COMPLETE), key),
            PRODUCTS, ACTOR);

        var rows = outbox();
        assertEquals(1, rows.size());
        var event = JSON.readValue((String) rows.getFirst().get("payload"), StockMovementEvent.class);
        assertEquals(StockMovementEvent.Direction.IN, event.direction());
        assertEquals(StockMovementEvent.SourceType.PURCHASE, event.source().type());
        assertEquals(purchase.getId(), event.source().documentId());
        assertEquals(1, event.lines().size());
        assertEquals(PRODUCT, event.lines().getFirst().productId());
        assertEquals(0, event.lines().getFirst().quantity().compareTo(new BigDecimal("2")));
        assertEquals(new BigDecimal("180.00"), event.lines().getFirst().cost());
        assertEquals(DATE, event.documentDate());
        assertNull(event.partId());
    }

    /** 2 boxes of 12 at 1,200.00 and 6 loose units at 90.00: 30 units that cost 2,940.00. */
    @Test
    void theBoxesBringTheUnitsTheyHoldAndTheirCost() {
        var boxes = new PurchaseLineCommand(PRODUCT, null, new BigDecimal("2"), new BigDecimal("1200.00"), BigDecimal.ZERO, new BigDecimal("18"))
            .withUnit("BOX", new BigDecimal("12"));
        var loose = new PurchaseLineCommand(PRODUCT, null, new BigDecimal("6"), new BigDecimal("90.00"), BigDecimal.ZERO, new BigDecimal("18"));
        var purchase = service.create(new CreatePurchaseCommand(received(PurchaseStatus.REGISTERED, ReceptionStatus.COMPLETE)
            .withLines(List.of(boxes, loose)), UUID.randomUUID()), PRODUCTS, ACTOR);

        var line = JSON.readValue((String) outbox().getFirst().get("payload"), StockMovementEvent.class).lines().getFirst();
        assertEquals(0, line.quantity().compareTo(new BigDecimal("30")));
        assertEquals(new BigDecimal("2940.00"), line.cost());

        var recorded = JSON.readValue(jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE topic = ?", String.class,
            PurchaseRecordedEvent.DEFAULT_TOPIC), PurchaseRecordedEvent.class).data().lines();
        assertEquals(List.of("24 x 100", "6 x 90"), recorded.stream().map(bought -> bought.quantity() + " x " + bought.unitCost()).toList());

        var saved = service.get(10, purchase.getId()).getLines();
        assertEquals("BOX", saved.getFirst().getUnit());
        assertEquals(new BigDecimal("12.000000"), saved.getFirst().getUnitFactor());
        assertEquals(0, saved.getFirst().getQuantity().compareTo(new BigDecimal("2")));
    }

    @Test
    void pendingOrPartialReceptionDraftsExpensesAndAssetsRegisterNothing() {
        service.create(new CreatePurchaseCommand(received(PurchaseStatus.REGISTERED, ReceptionStatus.PENDING),
            UUID.randomUUID()), PRODUCTS, ACTOR);
        service.create(new CreatePurchaseCommand(received(PurchaseStatus.REGISTERED, ReceptionStatus.PARTIAL),
            UUID.randomUUID()), PRODUCTS, ACTOR);
        service.create(new CreatePurchaseCommand(received(PurchaseStatus.DRAFT, ReceptionStatus.COMPLETE),
            UUID.randomUUID()), PRODUCTS, ACTOR);
        service.create(new CreatePurchaseCommand(expense(10, supplier, PurchaseStatus.REGISTERED), UUID.randomUUID()),
            PRODUCTS, ACTOR);
        service.create(new CreatePurchaseCommand(asset(10, supplier, PurchaseStatus.REGISTERED), UUID.randomUUID()),
            PRODUCTS, ACTOR);

        assertTrue(outbox().isEmpty());
    }

    @Test
    void registeringADraftRegistersTheMovement() {
        var draft = service.create(new CreatePurchaseCommand(received(PurchaseStatus.DRAFT, ReceptionStatus.COMPLETE),
            UUID.randomUUID()), PRODUCTS, ACTOR);

        service.update(new UpdatePurchaseCommand(draft.getId(), draft.getVersion(),
            received(PurchaseStatus.REGISTERED, ReceptionStatus.COMPLETE)), PRODUCTS, ACTOR);

        assertEquals(1, outbox().size());
    }

    private List<Map<String, Object>> outbox() {
        return jdbc.queryForList("SELECT id, payload::text AS payload FROM outbox_events WHERE topic = ?",
            StockMovementEvent.DEFAULT_TOPIC);
    }
}
