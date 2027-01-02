package com.sanigest.purchasing.service;

import static com.sanigest.purchasing.support.PurchaseCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.config.PostgreSqlTestConfig;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.OpeningPayable;
import com.sanigest.purchasing.dtos.command.RegisterSupplierPaymentCommand;
import com.sanigest.purchasing.dtos.command.WithholdingCommand;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;
import com.sanigest.purchasing.dtos.query.PayableQuery;
import com.sanigest.purchasing.dtos.query.PurchaseQuery;
import com.sanigest.purchasing.dtos.report.Report606;
import com.sanigest.purchasing.dtos.result.ImportResult;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.category.WithholdingConcept;
import com.sanigest.purchasing.enums.status.PaymentStatus;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;
import com.sanigest.purchasing.exceptions.OpeningPayableErrors;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierPaymentRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.support.SupplierCommands;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

/** Opening balances in a real PostgreSQL: they are paid like a purchase on credit, but they are not purchases. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class OpeningPayableIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate TODAY = LocalDate.parse("2026-12-20");
    private static final String PERSON = "00100000001";
    private static final Set<PurchaseType> ALL = EnumSet.allOf(PurchaseType.class);

    @Autowired private OpeningPayableService service;
    @Autowired private PayableService payables;
    @Autowired private PurchaseService purchases;
    @Autowired private SupplierService supplierService;
    @Autowired private SupplierNoteService notes;
    @Autowired private Report606Service reports;
    @Autowired private PurchaseRepository repository;
    @Autowired private SupplierPaymentRepository payments;
    @Autowired private SupplierRepository suppliers;
    @Autowired private JdbcTemplate jdbc;

    private UUID supplier;

    @BeforeEach
    void setUp() {
        clean();
        supplier = suppliers.save(Supplier.create(SupplierCommands.cash(10, PERSON), ACTOR)).getId();
    }

    @AfterEach
    void clean() {
        payments.deleteAll();
        repository.deleteAll();
        suppliers.deleteAll();
        jdbc.update("DELETE FROM purchase_sequences");
        jdbc.update("DELETE FROM supplier_payment_sequences");
        jdbc.update("TRUNCATE outbox_events");
    }

    private static OpeningPayable row(String taxId, String name, String number) {
        return new OpeningPayable(taxId, name, PurchaseType.EXPENSE, number, LocalDate.parse("2026-10-10"),
            LocalDate.parse("2026-11-10"), new BigDecimal("1180.00"), new BigDecimal("180.00"));
    }

    private ImportResult load(boolean validateOnly, OpeningPayable... rows) {
        return service.importAll(10, List.of(rows), ACTOR, validateOnly);
    }

    private Purchase opening(String number) {
        load(false, row(PERSON, null, number));
        return repository.findAll().stream().filter(purchase -> purchase.getNumber().equals(number)).findFirst()
            .orElseThrow();
    }

    private void pay(Purchase purchase, String amount, WithholdingCommand withholding) {
        payables.register(new RegisterSupplierPaymentCommand(10, purchase.getId(), new BigDecimal(amount),
            LocalDate.parse("2026-12-05"),
            SupplierPaymentMethod.CASH, ACCOUNT, null, null,
            repository.findById(purchase.getId()).orElseThrow().getVersion(),
            UUID.randomUUID(), withholding), ALL, ACTOR, "Ana", TODAY);
    }

    private static ServiceException rejected(Runnable call) {
        return assertThrows(ServiceException.class, call::run);
    }

    @Test
    void repeatingTheImportNeverDuplicates() {
        assertEquals(new ImportResult(1, List.of(1)), load(true, row(PERSON, null, "F-1"),
            row(null, "distribuidora sol srl", "f-1")));
        assertEquals(0, repository.count());
        assertEquals(1, load(false, row(PERSON, null, "F-1")).newCount());
        assertEquals(new ImportResult(1, List.of(0)), load(false, row(PERSON, null, "f-1"), row(PERSON, null, "F-2")));
        assertEquals(2, repository.count());
    }

    @Test
    void simultaneousImportsDoNotDuplicate() throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<ImportResult> task = () -> load(false, row(PERSON, null, "F-1"));
            var results = pool.invokeAll(List.of(task, task));
            assertEquals(1, results.get(0).get().newCount() + results.get(1).get().newCount());
        }
        assertEquals(1, repository.count());
    }

    @Test
    void aSupplierThatIsMissingOrAmbiguousIsReportedInItsRow() {
        suppliers.save(Supplier.create(SupplierCommands.cash(10, null), ACTOR));
        suppliers.save(Supplier.create(SupplierCommands.cash(11, SupplierCommands.RNC), ACTOR));

        assertEquals("rows[0].supplierTaxId: " + OpeningPayableErrors.UNKNOWN_TAX_ID + "; rows[1].supplierName: "
            + OpeningPayableErrors.AMBIGUOUS_NAME + "; rows[2].supplierName: " + OpeningPayableErrors.UNKNOWN_NAME,
            rejected(() -> load(false, row(SupplierCommands.RNC, null, "F-1"), row(null, "Distribuidora Sol SRL", "F-2"),
                row(null, "Nadie", "F-3"), row(PERSON, null, "F-4"))).getMessage());
        assertEquals(0, repository.count());
    }

    @Test
    void isPaidLikeACreditPurchase() {
        var opening = opening("F-1");
        var query = new PayableQuery(10, 0, 20, "f-1", null, null, null, null, null, null, false, null, TODAY, ALL);

        var list = payables.list(query, purchase -> purchase);
        assertEquals(new BigDecimal("1180.00"), list.totals().overdue());
        assertTrue(list.page().items().getFirst().isOpeningBalance());
        assertEquals(new BigDecimal("1180.00"), payables.bySupplier(query).totals().d31To60());
        assertEquals(new BigDecimal("1180.00"), supplierService.getOutstandingBalance(10, supplier, ALL));

        pay(opening, "180.00", WithholdingCommand.NONE);
        pay(opening, "1000.00", WithholdingCommand.NONE);
        var paid = payables.get(10, opening.getId(), TODAY);
        assertEquals(PaymentStatus.PAID, paid.purchase().getPaymentStatus());
        assertEquals(2, paid.payments().size());
    }

    @Test
    void isNotAPurchase() {
        var opening = opening("F-1");
        assertEquals(0, purchases.list(new PurchaseQuery(10, 0, 20, "", null, null, null, null,
            com.sanigest.purchasing.enums.sort.PurchaseSort.values()[0], ALL), purchase -> purchase).page().totalElements());
        assertEquals(ErrorCode.NOT_FOUND, rejected(() -> purchases.get(10, opening.getId())).getCode());
        assertEquals(ErrorCode.NOT_FOUND, rejected(() -> notes.list(10, opening.getId())).getCode());
        var own = purchases.create(new CreatePurchaseCommand(purchase(10, supplier, PurchaseStatus.REGISTERED,
            PaymentCondition.CREDIT), UUID.randomUUID()), Map.of(PRODUCT, new CatalogProduct("Papel", true, true)), ACTOR);
        load(false, row(PERSON, null, own.getNumber()));
        assertEquals(3, repository.count());
    }

    /** The 606 asks to send the document again in the month of the withholding, but not all its data is known here. */
    @Test
    void the606OnlyWarnsAboutItWhenItWasWithheld() {
        var opening = opening("F-1");
        assertEquals(List.of(), reports.buildReport(10, YearMonth.parse("2026-10"), SupplierCommands.RNC).excluded());
        pay(opening, "100.00", WithholdingCommand.NONE);
        assertEquals(List.of(), reports.buildReport(10, YearMonth.parse("2026-12"), SupplierCommands.RNC).excluded());

        pay(opening, "1080.00", new WithholdingCommand(WithholdingConcept.ISR_FEES, new BigDecimal("1000.00"), null, null));

        var report = reports.buildReport(10, YearMonth.parse("2026-12"), SupplierCommands.RNC);
        assertEquals(List.of(), report.rows());
        assertEquals(List.of(Report606.Reason.OPENING_BALANCE), report.excluded().stream().map(Report606.Excluded::reason).toList());
    }

    @Test
    void onlyAnOpeningBalanceWithoutPaymentsIsDeleted() {
        var opening = opening("F-1");
        var paid = opening("F-2");
        pay(paid, "1.00", WithholdingCommand.NONE);
        var normal = purchases.create(new CreatePurchaseCommand(purchase(10, supplier, PurchaseStatus.REGISTERED,
            PaymentCondition.CREDIT), UUID.randomUUID()), Map.of(PRODUCT, new CatalogProduct("Papel", true, true)), ACTOR);

        assertEquals(ErrorCode.NOT_FOUND, rejected(() -> service.delete(11, opening.getId(), ALL, ACTOR)).getCode());
        assertEquals(ErrorCode.NOT_FOUND, rejected(() -> service.delete(10, normal.getId(), ALL, ACTOR)).getCode());
        assertEquals(ErrorCode.PERMISSION_DENIED,
            rejected(() -> service.delete(10, opening.getId(), Set.of(PurchaseType.PURCHASE), ACTOR)).getCode());
        assertEquals(ErrorCode.ALREADY_EXISTS, rejected(() -> service.delete(10, paid.getId(), ALL, ACTOR)).getCode());
        service.delete(10, opening.getId(), ALL, ACTOR);
        assertEquals(2, repository.count());
    }
}
