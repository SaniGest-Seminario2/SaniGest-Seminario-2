package com.sanigest.purchasing.service;

import static com.sanigest.purchasing.support.PurchaseCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.config.PostgreSqlTestConfig;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseLineCommand;
import com.sanigest.purchasing.dtos.command.ReceptionLineCommand;
import com.sanigest.purchasing.dtos.command.RegisterReceptionCommand;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.status.ReceptionStatus;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.exceptions.ReceptionErrors;
import com.sanigest.purchasing.repository.PurchaseReceptionRepository;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.support.SupplierCommands;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** Partial and full receipts of goods in a real PostgreSQL, with the stock movement in the outbox. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class ReceptionServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final Map<UUID, CatalogProduct> PRODUCTS = Map.of(PRODUCT, new CatalogProduct("Papel bond carta", true, true));
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private PurchaseService purchases;
    @Autowired private ReceptionService service;
    @Autowired private PurchaseRepository purchaseRepository;
    @Autowired private PurchaseReceptionRepository receptionRepository;
    @Autowired private SupplierRepository suppliers;
    @Autowired private JdbcTemplate jdbc;

    private UUID supplier;

    @BeforeEach
    void clean() {
        reset();
        supplier = suppliers.save(com.sanigest.purchasing.entity.Supplier.create(SupplierCommands.cash(10, null),
            ACTOR)).getId();
    }

    /** The receipts have an FK to purchases: they are deleted before them, and also at the end, for the other classes. */
    @AfterEach
    void reset() {
        receptionRepository.deleteAll();
        purchaseRepository.deleteAll();
        suppliers.deleteAll();
        jdbc.update("DELETE FROM purchase_sequences");
        jdbc.update("DELETE FROM purchase_reception_sequences");
        jdbc.update("TRUNCATE outbox_events");
    }

    private Purchase create(PurchaseCommand values) {
        return purchases.create(new CreatePurchaseCommand(values, UUID.randomUUID()), PRODUCTS, ACTOR);
    }

    /** Registered purchase of 2 units of {@code PRODUCT}. */
    private Purchase registered(ReceptionStatus reception) {
        return create(purchase(10, supplier, PurchaseStatus.REGISTERED, PaymentCondition.CASH, reception));
    }

    private static RegisterReceptionCommand receive(Purchase purchase, long version, UUID product, String quantity,
        UUID key) {
        return new RegisterReceptionCommand(purchase.getCompanyId(), purchase.getId(), DATE.plusDays(1),
            "Caja golpeada",
            List.of(new ReceptionLineCommand(product, new BigDecimal(quantity))), version, key, null);
    }

    private ServiceException rejected(RegisterReceptionCommand command) {
        return assertThrows(ServiceException.class,
            () -> service.register(command, ACTOR, "Luis Almacén", DATE.plusDays(1)));
    }

    private List<StockMovementEvent> movements() {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE topic = ? ORDER BY created_at",
            String.class, StockMovementEvent.DEFAULT_TOPIC).stream()
            .map(json -> JSON.readValue(json, StockMovementEvent.class)).toList();
    }

    @Test
    void partialReceptionsAddTheirQuantitiesUntilThePurchaseIsComplete() {
        var purchase = registered(ReceptionStatus.PENDING);
        assertTrue(movements().isEmpty());

        var first = service.register(receive(purchase, purchase.getVersion(), PRODUCT, "0.5", UUID.randomUUID()), ACTOR,
            "Luis Almacén", DATE.plusDays(1));
        assertEquals("RCP-000001", first.reception().getNumber());
        assertEquals(ReceptionStatus.PARTIAL, first.detail().status());
        assertEquals(0, first.detail().products().getFirst().pending().compareTo(new BigDecimal("1.5")));

        // Between two partial receipts the version also goes up.
        var second = service.register(receive(purchase, first.detail().purchaseVersion(), PRODUCT, "1",
            UUID.randomUUID()), ACTOR, "Luis Almacén", DATE.plusDays(1));
        assertEquals(ReceptionStatus.PARTIAL, second.detail().status());
        assertTrue(second.detail().purchaseVersion() > first.detail().purchaseVersion());

        var last = service.register(receive(purchase, second.detail().purchaseVersion(), PRODUCT, "0.5",
            UUID.randomUUID()), ACTOR, "Luis Almacén", DATE.plusDays(1));
        assertEquals(ReceptionStatus.COMPLETE, last.detail().status());

        var read = service.list(10, purchase.getId());
        assertEquals(3, read.receptions().size());
        assertEquals("Papel bond carta", read.receptions().getFirst().getLines().getFirst().getProductName());
        assertEquals("Luis Almacén", read.receptions().getFirst().getCreatedByName());
        assertEquals(last.detail().purchaseVersion(), read.purchaseVersion());
        assertEquals(ReceptionStatus.COMPLETE, purchases.get(10, purchase.getId()).getReceptionStatus());

        var events = movements();
        assertEquals(3, events.stream().map(StockMovementEvent::eventId).distinct().count());
        assertTrue(events.stream().allMatch(stockMovementEvent -> stockMovementEvent.source().documentId()
            .equals(purchase.getId())
            && stockMovementEvent.source().documentNumber().equals(purchase.getNumber())
            && stockMovementEvent.direction() == StockMovementEvent.Direction.IN));
        assertEquals(0, events.stream().map(stockMovementEvent -> stockMovementEvent.lines().getFirst().quantity())
            .reduce(BigDecimal.ZERO,
            BigDecimal::add).compareTo(new BigDecimal("2")));
        // 200.00 less 10 %, by what arrives each time.
        assertEquals(List.of(new BigDecimal("45.00"), new BigDecimal("90.00"), new BigDecimal("45.00")),
            events.stream().map(stockMovementEvent -> stockMovementEvent.lines().getFirst().cost()).toList());
        assertEquals(List.of("RCP-000001", "RCP-000002", "RCP-000003"),
            events.stream().map(StockMovementEvent::partNumber).toList());
        assertTrue(events.stream().allMatch(stockMovementEvent -> stockMovementEvent.documentDate()
            .equals(DATE.plusDays(1)) && stockMovementEvent.partId() != null));
    }

    /** A box of 12 bought for 1,200.00 can arrive in two parts, counted in units. */
    @Test
    void whatArrivesIsCountedInTheProductsOwnUnit() {
        var purchase = create(purchase(10, supplier, PurchaseStatus.REGISTERED, PaymentCondition.CASH).withLines(List.of(
            new PurchaseLineCommand(PRODUCT, null, BigDecimal.ONE, new BigDecimal("1200.00"), BigDecimal.ZERO, new BigDecimal("18"))
                .withUnit("BOX", new BigDecimal("12")))));
        assertEquals("lines[0].quantity: receptionOverPending(quantity=12)",
            rejected(receive(purchase, new ReceptionLineCommand(PRODUCT, new BigDecimal("13")))).getMessage());

        service.register(receive(purchase, new ReceptionLineCommand(PRODUCT, new BigDecimal("5"))), ACTOR, "Ana", DATE.plusDays(1));

        assertEquals(new BigDecimal("500.00"), movements().getFirst().lines().getFirst().cost());
    }

    /** A line per lot: among all of them they do not exceed what is pending, and they cost what the product does. */
    @Test
    void aProductArrivesInSeveralLots() {
        var purchase = registered(ReceptionStatus.PENDING);
        var may = LocalDate.of(2027, 5, 31);
        assertEquals("lines[1].quantity: receptionOverPending(quantity=2)", rejected(receive(purchase,
            new ReceptionLineCommand(PRODUCT, new BigDecimal("1.5"), "MAY", may),
            new ReceptionLineCommand(PRODUCT, BigDecimal.ONE, "JUN", null))).getMessage());

        service.register(receive(purchase, new ReceptionLineCommand(PRODUCT, new BigDecimal("0.5"), "MAY", may),
            new ReceptionLineCommand(PRODUCT, BigDecimal.ONE, "JUN", null)), ACTOR, "Luis Almacén", DATE.plusDays(1));

        var read = service.list(10, purchase.getId());
        assertEquals(List.of("MAY " + may, "JUN null"), read.receptions().getFirst().getLines().stream()
            .map(purchaseReceptionLine -> purchaseReceptionLine.getLot() + " " + purchaseReceptionLine.getExpiresOn())
            .toList());
        assertEquals(0, read.products().getFirst().pending().compareTo(new BigDecimal("0.5")));
        var line = movements().getFirst().lines().getFirst();
        assertEquals(0, line.quantity().compareTo(new BigDecimal("1.5")));
        assertEquals(new BigDecimal("135.00"), line.cost());
        assertEquals(List.of("MAY " + may + " 0.5", "JUN null 1"),
            line.lots().stream().map(lot -> lot.lot() + " " + lot.expiresOn() + " " + lot.quantity()
                .stripTrailingZeros().toPlainString()).toList());
    }

    @Test
    void theSerialsThatArriveAreKeptAndEnterAsSingleUnits() {
        var purchase = registered(ReceptionStatus.PENDING);
        service.register(receive(purchase, new ReceptionLineCommand(PRODUCT, new BigDecimal("2"), null, null, List.of("S1", "S2"))),
            ACTOR, "Luis Almacén", DATE.plusDays(1));

        assertEquals(List.of("S1", "S2"),
            service.list(10, purchase.getId()).receptions().getFirst().getLines().getFirst().getSerials());
        assertEquals(List.of("S1 1", "S2 1"), movements().getFirst().lines().getFirst().lots().stream()
            .map(lot -> lot.lot() + " " + lot.quantity().stripTrailingZeros().toPlainString()).toList());
    }

    private static RegisterReceptionCommand receive(Purchase purchase, ReceptionLineCommand... lines) {
        return new RegisterReceptionCommand(purchase.getCompanyId(), purchase.getId(), DATE.plusDays(1), null,
            List.of(lines), purchase.getVersion(),
            UUID.randomUUID(), null);
    }

    @Test
    void theSameKeyRegistersOnce() {
        var purchase = registered(ReceptionStatus.PENDING);
        var command = receive(purchase, purchase.getVersion(), PRODUCT, "1", UUID.randomUUID());
        var first = service.register(command, ACTOR, "Luis Almacén", DATE.plusDays(1));
        var repeated = service.register(command, ACTOR, "Luis Almacén", DATE.plusDays(1));

        assertEquals(first.reception().getId(), repeated.reception().getId());
        assertEquals(1, receptionRepository.count());
        assertEquals(1, movements().size());
    }

    @Test
    void rejectsMoreThanPendingOtherProductsAndFutureDates() {
        var purchase = registered(ReceptionStatus.PENDING);
        long version = purchase.getVersion();
        assertEquals("lines[0].quantity: receptionOverPending(quantity=2)",
            rejected(receive(purchase, version, PRODUCT, "2.0001", UUID.randomUUID())).getMessage());
        assertEquals("lines[0].productId: productNotInPurchase",
            rejected(receive(purchase, version, UUID.randomUUID(), "1", UUID.randomUUID())).getMessage());
        var early = assertThrows(ServiceException.class, () -> service.register(
            receive(purchase, version, PRODUCT, "1", UUID.randomUUID()), ACTOR, "Luis", DATE));
        assertEquals("receptionDate: dateInFuture", early.getMessage());
        assertEquals(0, receptionRepository.count());
        assertTrue(movements().isEmpty());
    }

    @Test
    void staleVersionAndCompletePurchasesConflict() {
        var purchase = registered(ReceptionStatus.PENDING);
        assertEquals(ErrorCode.ALREADY_EXISTS,
            rejected(receive(purchase, purchase.getVersion() + 1, PRODUCT, "1", UUID.randomUUID())).getCode());

        var complete = registered(ReceptionStatus.COMPLETE);
        assertEquals(ReceptionErrors.ALREADY_COMPLETE,
            rejected(receive(complete, complete.getVersion(), PRODUCT, "1", UUID.randomUUID())).getMessage());
        var detail = service.list(10, complete.getId());
        assertTrue(detail.receptions().isEmpty());
        assertEquals(0, detail.products().getFirst().pending().signum());
    }

    @Test
    void draftsExpensesAndOtherCompaniesAreNotFound() {
        var draft = create(purchase(10, supplier, PurchaseStatus.DRAFT, PaymentCondition.CASH));
        var expense = create(expense(10, supplier, PurchaseStatus.REGISTERED));
        var purchase = registered(ReceptionStatus.PENDING);
        for (var lookup : List.<Callable<?>>of(() -> service.list(10, draft.getId()),
                () -> service.list(10, expense.getId()), () -> service.list(11, purchase.getId()))) {
            assertEquals(ErrorCode.NOT_FOUND, assertThrows(ServiceException.class, lookup::call).getCode());
        }
    }

    @Test
    void twoSimultaneousReceptionsNeverReceiveMoreThanBought() throws Exception {
        var purchase = registered(ReceptionStatus.PENDING);
        var tasks = new ArrayList<Callable<Boolean>>();
        for (int i = 0; i < 2; i++) {
            tasks.add(() -> {
                try {
                    service.register(receive(purchase, purchase.getVersion(), PRODUCT, "2", UUID.randomUUID()), ACTOR,
                        "Luis Almacén", DATE.plusDays(1));
                    return true;
                } catch (ServiceException exception) {
                    assertEquals(ErrorCode.ALREADY_EXISTS, exception.getCode());
                    return false;
                }
            });
        }
        try (var pool = Executors.newFixedThreadPool(2)) {
            int accepted = 0;
            for (var result : pool.invokeAll(tasks)) if (result.get()) accepted++;
            assertEquals(1, accepted);
        }
        assertEquals(1, movements().size());
    }

    @Test
    void eachReceptionStoresAndSendsItsWarehouse() {
        var purchase = create(purchase(10, supplier, PurchaseStatus.REGISTERED, PaymentCondition.CASH,
            ReceptionStatus.PENDING).withWarehouse(PRODUCT));
        assertEquals(java.util.Optional.of(PRODUCT), service.warehouseOf(10, purchase.getId()));
        assertThrows(ServiceException.class, () -> service.warehouseOf(11, purchase.getId()));

        UUID other = UUID.randomUUID();
        service.register(receive(purchase, purchase.getVersion(), PRODUCT, "1", UUID.randomUUID()).withWarehouse(other),
            ACTOR, "Luis Almacén", DATE.plusDays(1));
        assertEquals(other, service.list(10, purchase.getId()).receptions().getFirst().getWarehouseId());
        assertEquals(other, movements().getFirst().lines().getFirst().warehouseId());

        create(purchase(10, supplier, PurchaseStatus.REGISTERED, PaymentCondition.CASH, ReceptionStatus.COMPLETE)
            .withWarehouse(other));
        assertEquals(other, movements().getLast().lines().getFirst().warehouseId());
    }
}
