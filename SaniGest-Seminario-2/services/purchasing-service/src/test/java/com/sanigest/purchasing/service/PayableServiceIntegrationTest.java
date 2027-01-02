package com.sanigest.purchasing.service;

import static com.sanigest.purchasing.support.PurchaseCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.config.PostgreSqlTestConfig;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.RegisterSupplierPaymentCommand;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;
import com.sanigest.purchasing.dtos.query.PayableQuery;
import com.sanigest.purchasing.dtos.query.SupplierQuery;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.filter.PayableAging;
import com.sanigest.purchasing.enums.filter.PayableStatusFilter;
import com.sanigest.purchasing.enums.sort.SupplierSort;
import com.sanigest.purchasing.enums.status.PaymentStatus;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;
import com.sanigest.purchasing.exceptions.PayableErrors;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierPaymentRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.support.SupplierCommands;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Supplier payments and accounts payable in a real PostgreSQL, with the schema of the Flyway migrations. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class PayableServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final Map<UUID, CatalogProduct> PRODUCTS = Map.of(PRODUCT, new CatalogProduct("Papel bond carta", true, true));
    /** Document of 2026-03-10, due on 2026-04-09: on 2026-04-15 it is 6 days overdue. */
    private static final LocalDate TODAY = LocalDate.parse("2026-04-15");
    private static final BigDecimal TOTAL = new BigDecimal("212.40");
    private static final Set<PurchaseType> ALL = EnumSet.allOf(PurchaseType.class);

    @Autowired private PurchaseService purchases;
    @Autowired private PayableService service;
    @Autowired private SupplierService supplierService;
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

    /** Payments have an FK to purchases: they are deleted before them, and also at the end, for the other test classes. */
    @AfterEach
    void reset() {
        paymentRepository.deleteAll();
        purchaseRepository.deleteAll();
        suppliers.deleteAll();
        jdbc.update("DELETE FROM purchase_sequences");
        jdbc.update("DELETE FROM supplier_payment_sequences");
    }

    private Purchase create(PurchaseCommand values) {
        return purchases.create(new CreatePurchaseCommand(values, UUID.randomUUID()), PRODUCTS, ACTOR);
    }

    private Purchase credit(long companyId) {
        return create(purchase(companyId, supplier, PurchaseStatus.REGISTERED, PaymentCondition.CREDIT));
    }

    private static RegisterSupplierPaymentCommand pay(Purchase purchase, long version, String amount, UUID key) {
        return new RegisterSupplierPaymentCommand(purchase.getCompanyId(), purchase.getId(), new BigDecimal(amount),
            LocalDate.parse("2026-03-20"), SupplierPaymentMethod.TRANSFER, ACCOUNT, "TRX-1", null, version, key);
    }

    private static PayableQuery query(PayableStatusFilter status, PayableAging aging, boolean includePaid) {
        return new PayableQuery(10, 0, 20, null, status, aging, null, null, null, null, includePaid, null, TODAY, ALL);
    }

    @Test
    void partialThenFullPaymentUpdatesBalanceStatusAndVersion() {
        var purchase = credit(10);

        var first = service.register(pay(purchase, purchase.getVersion(), "100.00", UUID.randomUUID()), ALL, ACTOR,
            "Carla Contable", TODAY);
        assertEquals("PAG-000001", first.payment().getNumber());
        assertEquals("Carla Contable", first.payment().getCreatedByName());
        assertEquals(PaymentStatus.PARTIAL, first.purchase().getPaymentStatus());
        assertEquals(new BigDecimal("112.40"), first.purchase().getBalance());
        assertTrue(first.purchase().getVersion() > purchase.getVersion());

        var second = service.register(pay(purchase, first.purchase().getVersion(), "112.40", UUID.randomUUID()), ALL,
            ACTOR, "Carla Contable", TODAY);
        assertEquals("PAG-000002", second.payment().getNumber());
        assertEquals(PaymentStatus.PAID, second.purchase().getPaymentStatus());
        assertEquals(0, second.purchase().getBalance().signum());

        // The purchase record sees the balance and the status that the payments moved.
        var stored = purchases.get(10, purchase.getId());
        assertEquals(PaymentStatus.PAID, stored.getPaymentStatus());
        assertEquals(2, service.get(10, purchase.getId(), TODAY).payments().size());
    }

    /** The supplier's "Balance pendiente": it goes up when a purchase is registered on credit and down with each payment. */
    @Test
    void supplierBalanceFollowsItsCreditPurchasesAndPayments() {
        assertEquals(new BigDecimal("0.00"), supplierService.getOutstandingBalance(10, supplier, ALL));

        var purchase = credit(10);
        create(purchase(10, supplier, PurchaseStatus.REGISTERED, PaymentCondition.CASH));
        create(purchase(10, supplier, PurchaseStatus.DRAFT, PaymentCondition.CREDIT));
        assertEquals(TOTAL, supplierService.getOutstandingBalance(10, supplier, ALL));

        service.register(pay(purchase, purchase.getVersion(), "100.00", UUID.randomUUID()), ALL, ACTOR, "Ana", TODAY);
        assertEquals(new BigDecimal("112.40"), supplierService.getOutstandingBalance(10, supplier, ALL));
        assertEquals(new BigDecimal("0.00"),
            supplierService.getOutstandingBalance(10, supplier, Set.of(PurchaseType.EXPENSE)));
        assertEquals(new BigDecimal("0.00"), supplierService.getOutstandingBalance(11, supplier, ALL));
        assertNull(supplierService.getOutstandingBalance(10, supplier, Set.of()));

        var row = supplierService.list(new SupplierQuery(10, 0, 20, "", null, SupplierSort.NAME_ASC), ALL,
            (supplier, owed) -> owed);
        assertEquals(java.util.List.of(new BigDecimal("112.40")), row.items());
    }

    @Test
    void conflictsAndValidations() {
        var purchase = credit(10);

        var stale = assertThrows(ServiceException.class, () -> service.register(
            pay(purchase, purchase.getVersion() + 1, "10.00", UUID.randomUUID()), ALL, ACTOR, "Ana", TODAY));
        assertEquals(ErrorCode.ALREADY_EXISTS, stale.getCode());
        assertEquals(PayableErrors.VERSION_CONFLICT, stale.getMessage());

        var tooMuch = assertThrows(ServiceException.class, () -> service.register(
            pay(purchase, purchase.getVersion(), "212.41", UUID.randomUUID()), ALL, ACTOR, "Ana", TODAY));
        assertEquals(ErrorCode.INVALID_ARGUMENT, tooMuch.getCode());
        assertTrue(tooMuch.getMessage().contains("overBalanceDue"));

        var early = new RegisterSupplierPaymentCommand(10, purchase.getId(), BigDecimal.TEN, DATE.minusDays(1),
            SupplierPaymentMethod.CASH, ACCOUNT, null, null, purchase.getVersion(), UUID.randomUUID());
        var before = assertThrows(ServiceException.class, () -> service.register(early, ALL, ACTOR, "Ana", TODAY));
        assertTrue(before.getMessage().contains("beforeDocumentDate"));

        var future = new RegisterSupplierPaymentCommand(10, purchase.getId(), BigDecimal.TEN, TODAY.plusDays(1),
            SupplierPaymentMethod.CASH, ACCOUNT, null, null, purchase.getVersion(), UUID.randomUUID());
        var after = assertThrows(ServiceException.class, () -> service.register(future, ALL, ACTOR, "Ana", TODAY));
        assertTrue(after.getMessage().contains("dateInFuture"));

        var paid = service.register(pay(purchase, purchase.getVersion(), "212.40", UUID.randomUUID()), ALL, ACTOR,
            "Ana", TODAY);
        var again = assertThrows(ServiceException.class, () -> service.register(
            pay(purchase, paid.purchase().getVersion(), "1.00", UUID.randomUUID()), ALL, ACTOR, "Ana", TODAY));
        assertEquals(PayableErrors.ALREADY_PAID, again.getMessage());
    }

    @Test
    void payingATypeTheUserCannotReadIsDenied() {
        var purchase = credit(10);

        var exception = assertThrows(ServiceException.class, () -> service.register(
            pay(purchase, purchase.getVersion(), "10.00", UUID.randomUUID()), EnumSet.of(PurchaseType.EXPENSE), ACTOR,
            "Ana", TODAY));
        assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());
        assertTrue(paymentRepository.findAll().isEmpty());
    }

    @Test
    void cashDraftsAndOtherCompaniesAreNotPayables() {
        var cash = create(purchase(10, supplier, PurchaseStatus.REGISTERED, PaymentCondition.CASH));
        var draft = create(purchase(10, supplier, PurchaseStatus.DRAFT, PaymentCondition.CREDIT));
        var otherSupplier = suppliers.save(com.sanigest.purchasing.entity.Supplier.create(
            SupplierCommands.cash(11, null), ACTOR)).getId();
        var foreign = create(purchase(11, otherSupplier, PurchaseStatus.REGISTERED, PaymentCondition.CREDIT));

        for (var purchase : new Purchase[] {cash, draft}) {
            var exception = assertThrows(ServiceException.class, () -> service.get(10, purchase.getId(), TODAY));
            assertEquals(ErrorCode.NOT_FOUND, exception.getCode());
            assertThrows(ServiceException.class, () -> service.register(pay(purchase, purchase.getVersion(), "1.00",
                UUID.randomUUID()), ALL, ACTOR, "Ana", TODAY));
        }
        assertThrows(ServiceException.class, () -> service.get(10, foreign.getId(), TODAY));
        assertEquals(0, service.list(query(null, null, true), purchase -> purchase).page().totalElements());
    }

    @Test
    void theSameKeyReturnsTheSamePayment() {
        var purchase = credit(10);
        var key = UUID.randomUUID();
        var first = service.register(pay(purchase, purchase.getVersion(), "100.00", key), ALL, ACTOR, "Ana", TODAY);

        var repeated = service.register(pay(purchase, purchase.getVersion(), "100.00", key), ALL, ACTOR, "Ana", TODAY);

        assertEquals(first.payment().getId(), repeated.payment().getId());
        assertEquals(1, paymentRepository.count());
        assertTrue(service.findByIdempotencyKey(11, key).isEmpty());
    }

    @Test
    void listsFiltersByStatusAgingAndTypeAndSumsTotals() {
        var overdue = credit(10);
        var paid = credit(10);
        service.register(pay(paid, paid.getVersion(), "212.40", UUID.randomUUID()), ALL, ACTOR, "Ana", TODAY);

        var open = service.list(query(null, null, false), purchase -> purchase);
        assertEquals(1, open.page().totalElements());
        assertEquals(overdue.getId(), open.page().items().get(0).getId());
        assertEquals(TOTAL, open.totals().outstanding());
        assertEquals(TOTAL, open.totals().overdue());
        assertEquals(TOTAL, open.totals().d1To30());
        assertEquals(0, open.totals().current().signum());
        assertEquals(TOTAL, open.totals().paidInRange());

        assertEquals(2, service.list(query(null, null, true), purchase -> purchase).page().totalElements());
        assertEquals(1, service.list(query(PayableStatusFilter.PAID, null, false), purchase -> purchase).page()
            .totalElements());
        assertEquals(1, service.list(query(PayableStatusFilter.OVERDUE, null, false), purchase -> purchase).page()
            .totalElements());
        assertEquals(1, service.list(query(null, PayableAging.D1_30, false), purchase -> purchase).page()
            .totalElements());
        assertEquals(0, service.list(query(null, PayableAging.CURRENT, false), purchase -> purchase).page()
            .totalElements());
        // Without PURCHASES_READ, purchases do not appear.
        assertEquals(0, service.list(query(null, null, true).withVisibleTypes(EnumSet.of(PurchaseType.EXPENSE)),
            purchase -> purchase).page().totalElements());
    }

    /** One row per supplier with a balance; without the types the user cannot read. */
    @Test
    void agingBySupplierGroupsOpenBalancesOfTheReadableTypes() {
        var partial = credit(10);
        service.register(pay(partial, partial.getVersion(), "100.00", UUID.randomUUID()), ALL, ACTOR, "Ana", TODAY);
        var old = credit(10);
        jdbc.update("UPDATE purchases SET document_date = ?, due_date = ? WHERE id = ?", TODAY.minusDays(130),
            TODAY.minusDays(100), old.getId());
        var paid = credit(10);
        service.register(pay(paid, paid.getVersion(), "212.40", UUID.randomUUID()), ALL, ACTOR, "Ana", TODAY);

        var result = service.bySupplier(query(null, null, false));

        assertEquals(1, result.page().totalElements());
        var row = result.page().items().getFirst();
        assertEquals(supplier, row.supplierId());
        assertEquals(new BigDecimal("324.80"), row.balances().outstanding());
        assertEquals(new BigDecimal("112.40"), row.balances().d1To30());
        assertEquals(TOTAL, row.balances().d90Plus());
        assertEquals(row.balances(), result.totals());

        var hidden = service.bySupplier(query(null, null, false).withVisibleTypes(EnumSet.of(PurchaseType.EXPENSE)));
        assertEquals(0, hidden.page().totalElements());
        assertEquals(new BigDecimal("0.00"), hidden.totals().outstanding());
    }
}
