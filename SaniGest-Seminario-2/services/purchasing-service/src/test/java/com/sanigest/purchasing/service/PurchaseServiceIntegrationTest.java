package com.sanigest.purchasing.service;

import static com.sanigest.purchasing.support.PurchaseCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.config.PostgreSqlTestConfig;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.UpdatePurchaseCommand;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;
import com.sanigest.purchasing.dtos.query.PurchaseQuery;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.category.ExpenseCategory;
import com.sanigest.purchasing.enums.filter.PurchaseListStatus;
import com.sanigest.purchasing.enums.sort.PurchaseSort;
import com.sanigest.purchasing.enums.status.PaymentStatus;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.type.CostType;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.exceptions.PurchaseErrors;
import com.sanigest.purchasing.repository.ProductUsageRepository;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.support.SupplierCommands;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Real persistence in PostgreSQL with the schema of the Flyway migrations. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class PurchaseServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final Map<UUID, CatalogProduct> PRODUCTS = Map.of(PRODUCT, new CatalogProduct("Papel bond carta", true, true));

    @Autowired private PurchaseService service;
    @Autowired private PurchaseRepository repository;
    @Autowired private ProductUsageRepository usage;
    @Autowired private SupplierRepository suppliers;
    @Autowired private JdbcTemplate jdbc;

    private UUID supplier;

    @BeforeEach
    void clean() {
        repository.deleteAll();
        suppliers.deleteAll();
        jdbc.update("DELETE FROM purchase_sequences");
        supplier = suppliers.save(com.sanigest.purchasing.entity.Supplier.create(SupplierCommands.cash(10, null),
            ACTOR)).getId();
    }

    private Purchase create(PurchaseCommand values) {
        return service.create(new CreatePurchaseCommand(values, UUID.randomUUID()), PRODUCTS, ACTOR);
    }

    private static PurchaseQuery query(PurchaseListStatus status, String text) {
        return new PurchaseQuery(10, 0, 20, text, null, status, null, null, PurchaseSort.DOCUMENT_DATE_DESC, null);
    }

    @Test
    void calculatesAmountsSnapshotsNamesAndNumbersPerCompany() {
        var first = create(purchase(10, supplier, PurchaseStatus.REGISTERED, PaymentCondition.CREDIT));
        var second = create(expense(10, supplier, PurchaseStatus.REGISTERED));

        assertEquals("CMP-000001", first.getNumber());
        assertEquals("CMP-000002", second.getNumber());
        assertEquals(new BigDecimal("212.40"), first.getTotal());
        assertEquals(new BigDecimal("212.40"), first.getBalance());
        assertEquals(PaymentStatus.PENDING, first.getPaymentStatus());
        assertEquals("Distribuidora Sol SRL", first.getSupplierName());
        assertEquals("Papel bond carta", first.getLines().getFirst().getProductName());
        assertEquals("Papel bond carta", first.getConcept());
        assertEquals(new BigDecimal("1180.00"), second.getTotal());
        assertEquals(PaymentStatus.PAID, second.getPaymentStatus());
        assertEquals(new BigDecimal("0.00"), second.getBalance());
    }

    @Test
    void aPurchaseUsesItsItemsOnlyInItsCompany() {
        assertFalse(usage.isInUse(10, PRODUCT));
        create(purchase(10, supplier, PurchaseStatus.DRAFT, PaymentCondition.CASH));
        assertTrue(usage.isInUse(10, PRODUCT));
        assertFalse(usage.isInUse(20, PRODUCT));
    }

    @Test
    void theCostTypeAndTheServicesTakeTheUsualValuesOfEachType() {
        var purchase = create(purchase(10, supplier, PurchaseStatus.REGISTERED, PaymentCondition.CREDIT));
        assertEquals(CostType.COST_OF_SALES, purchase.getCostType());
        assertEquals(new BigDecimal("180.00"), purchase.getGoodsAmount());
        assertEquals(new BigDecimal("0.00"), purchase.getServicesAmount());

        var expense = create(expense(10, supplier, PurchaseStatus.REGISTERED));
        assertEquals(CostType.WORK_SUPPLIES_SERVICES, expense.getCostType());
        assertEquals(new BigDecimal("0.00"), expense.getGoodsAmount());
        assertEquals(new BigDecimal("1000.00"), expense.getServicesAmount());
        assertEquals(CostType.LEASES, CostType.defaultFor(PurchaseType.EXPENSE, ExpenseCategory.RENT));

        var command = asset(10, supplier, PurchaseStatus.REGISTERED);
        assertEquals(CostType.ASSET_ACQUISITION, create(command).getCostType());
        var asset = create(new PurchaseCommand(10, command.type(), supplier, command.documentDate(), null,
            command.receiptType(), null,
            command.paymentCondition(), null, null, command.status(), command.lines(), null, null,
            command.assetCategory(), null,
            command.cashPayment(), CostType.FIXED_ASSETS, new BigDecimal("120")));
        assertEquals(CostType.FIXED_ASSETS, asset.getCostType());
        assertEquals(new BigDecimal("380.00"), asset.getGoodsAmount());
        assertEquals(new BigDecimal("120.00"), asset.getServicesAmount());
    }

    @Test
    void draftsHaveNoPaymentStatusAndDoNotCountInTotals() {
        create(purchase(10, supplier, PurchaseStatus.DRAFT, PaymentCondition.CREDIT));
        create(expense(10, supplier, PurchaseStatus.REGISTERED));
        create(asset(10, supplier, PurchaseStatus.REGISTERED));
        create(purchase(10, supplier, PurchaseStatus.REGISTERED, PaymentCondition.CREDIT));

        var page = service.list(query(null, ""), purchase -> purchase);
        assertEquals(4, page.page().totalElements());
        var totals = page.totals();
        assertEquals(new BigDecimal("212.40"), totals.purchases());
        assertEquals(new BigDecimal("1180.00"), totals.expenses());
        assertEquals(new BigDecimal("500.00"), totals.assets());
        assertEquals(new BigDecimal("212.40"), totals.outstanding());
        assertEquals(new BigDecimal("1680.00"), totals.paid());
        assertEquals(new BigDecimal("1892.40"), totals.total());

        var drafts = service.list(query(PurchaseListStatus.DRAFT, ""), purchase -> purchase);
        assertEquals(1, drafts.page().totalElements());
        assertNull(drafts.page().items().getFirst().getPaymentStatus());
        assertEquals(new BigDecimal("0.00"), drafts.totals().total());
        assertEquals(1, service.list(query(PurchaseListStatus.PENDING, ""), purchase -> purchase).page()
            .totalElements());
    }

    @Test
    void searchIgnoresAccentsAndCaseAndRespectsVisibleTypes() {
        create(expense(10, supplier, PurchaseStatus.REGISTERED));
        create(asset(10, supplier, PurchaseStatus.REGISTERED));

        assertEquals(1, service.list(query(null, "ELÉCTRICIDAD"), purchase -> purchase).page().totalElements());
        assertEquals(1, service.list(query(null, "escritorio"), purchase -> purchase).page().totalElements());
        assertEquals(2, service.list(query(null, "cmp-0000"), purchase -> purchase).page().totalElements());
        assertEquals(0, service.list(query(null, "%"), purchase -> purchase).page().totalElements());

        var onlyExpenses = query(null, "").withVisibleTypes(EnumSet.of(PurchaseType.EXPENSE));
        var page = service.list(onlyExpenses, purchase -> purchase);
        assertEquals(1, page.page().totalElements());
        assertEquals(new BigDecimal("0.00"), page.totals().assets());
    }

    @Test
    void sameIdempotencyKeyReturnsTheSameRecord() {
        var key = UUID.randomUUID();
        var command = new CreatePurchaseCommand(expense(10, supplier, PurchaseStatus.REGISTERED), key);
        var first = service.create(command, PRODUCTS, ACTOR);
        var second = service.create(command, PRODUCTS, ACTOR);
        assertEquals(first.getId(), second.getId());
        assertEquals(1, repository.count());
    }

    @Test
    void theSameSupplierInvoiceIsNotRegisteredTwice() {
        var values = purchase(10, supplier, PurchaseStatus.REGISTERED, PaymentCondition.CREDIT);
        create(values);
        var other = suppliers.save(com.sanigest.purchasing.entity.Supplier.create(
            SupplierCommands.cash(10, "101010101"), ACTOR)).getId();

        var exception = assertThrows(ServiceException.class, () -> create(values));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertEquals(PurchaseErrors.NCF_REPEATED.formatted("CMP-000001"), exception.getMessage());

        var draft = create(with(values, supplier, PurchaseStatus.DRAFT));
        assertThrows(ServiceException.class, () -> service.update(new UpdatePurchaseCommand(draft.getId(),
            draft.getVersion(), values), PRODUCTS, ACTOR));
        create(with(values, other, PurchaseStatus.REGISTERED));
        assertEquals(3, repository.count());
    }

    private static PurchaseCommand with(PurchaseCommand command, UUID supplierId, PurchaseStatus status) {
        return new PurchaseCommand(command.companyId(), command.type(), supplierId, command.documentDate(),
            command.supplierInvoiceNumber(),
            command.receiptType(), command.ncf(), command.paymentCondition(), command.dueDate(), command.notes(),
            status, command.lines(), command.receptionStatus(),
            command.warehouse(), command.assetCategory(), command.expense(), command.cashPayment(), command.costType(),
            command.servicesAmount());
    }

    @Test
    void concurrentCreatesGetDistinctNumbers() throws Exception {
        var barrier = new CyclicBarrier(4);
        Callable<String> task = () -> {
            barrier.await();
            return create(expense(10, supplier, PurchaseStatus.REGISTERED)).getNumber();
        };
        try (var pool = Executors.newFixedThreadPool(4)) {
            var futures = pool.invokeAll(java.util.List.of(task, task, task, task));
            var numbers = new java.util.HashSet<String>();
            for (var future : futures) numbers.add(future.get());
            assertEquals(Set.of("CMP-000001", "CMP-000002", "CMP-000003", "CMP-000004"), numbers);
        }
    }

    @Test
    void draftCanChangeTypeAndBeRegisteredThenBecomesImmutable() {
        var draft = create(purchase(10, supplier, PurchaseStatus.DRAFT, PaymentCondition.CASH));

        var registered = service.update(new UpdatePurchaseCommand(draft.getId(), draft.getVersion(),
            expense(10, supplier, PurchaseStatus.REGISTERED)), Map.of(), ACTOR);
        assertEquals(PurchaseType.EXPENSE, registered.getType());
        assertEquals(0, registered.getLines().size());
        assertEquals(draft.getNumber(), registered.getNumber());
        assertEquals(PaymentStatus.PAID, registered.getPaymentStatus());

        var exception = assertThrows(ServiceException.class,
            () -> service.update(new UpdatePurchaseCommand(draft.getId(),
            registered.getVersion(), expense(10, supplier, PurchaseStatus.REGISTERED)), Map.of(), ACTOR));
        assertEquals(ErrorCode.ALREADY_EXISTS, exception.getCode());
        assertEquals(PurchaseErrors.ALREADY_REGISTERED, exception.getMessage());
    }

    @Test
    void staleVersionIsAConflict() {
        var draft = create(expense(10, supplier, PurchaseStatus.DRAFT));
        var exception = assertThrows(ServiceException.class,
            () -> service.update(new UpdatePurchaseCommand(draft.getId(),
            draft.getVersion() + 1, expense(10, supplier, PurchaseStatus.DRAFT)), Map.of(), ACTOR));
        assertEquals(ErrorCode.ALREADY_EXISTS, exception.getCode());
    }

    @Test
    void otherCompanyRecordsAndInactiveOrForeignSuppliersAreRejected() {
        var mine = create(expense(10, supplier, PurchaseStatus.REGISTERED));
        assertEquals(ErrorCode.NOT_FOUND,
            assertThrows(ServiceException.class, () -> service.get(20, mine.getId())).getCode());

        var exception = assertThrows(ServiceException.class, () -> create(expense(20, supplier, PurchaseStatus.DRAFT)));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertEquals("supplierId: supplierNotFound", exception.getMessage());

        jdbc.update("UPDATE suppliers SET status = 'INACTIVE' WHERE id = ?", supplier);
        exception = assertThrows(ServiceException.class, () -> create(expense(10, supplier, PurchaseStatus.DRAFT)));
        assertEquals("supplierId: supplierInactive", exception.getMessage());
    }
}
