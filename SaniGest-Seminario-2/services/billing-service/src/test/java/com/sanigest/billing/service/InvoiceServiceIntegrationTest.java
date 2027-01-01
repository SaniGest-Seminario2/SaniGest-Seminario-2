package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceCommand;
import com.sanigest.billing.dtos.command.UpdateInvoiceCommand;
import com.sanigest.billing.dtos.query.InvoiceQuery;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.filter.InvoiceListStatus;
import com.sanigest.billing.enums.sort.InvoiceSort;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.status.PaymentStatus;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.ProductType;
import com.sanigest.billing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.billing.exceptions.InvoiceErrors;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.support.Invoices;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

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
class InvoiceServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");

    @Autowired private com.sanigest.billing.repository.sequence.NcfSequence ncfRanges;
    @Autowired private InvoiceService service;
    @Autowired private InvoiceRepository repository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private com.sanigest.billing.repository.InvoiceQuotaRepository quota;

    @BeforeEach
    void clean() {
        Invoices.insertAccounts(jdbc);
        // Collections reference invoices (FK): another test class may have left some.
        jdbc.update("DELETE FROM invoice_payments");
        jdbc.update("DELETE FROM payment_sequences");
        repository.deleteAll();
        jdbc.update("DELETE FROM invoice_sequences");
        jdbc.update("DELETE FROM ncf_sequences");
        NcfRanges.load(jdbc);
        jdbc.update("DELETE FROM invoice_usage");
    }

    @Test
    void thePlatformPanelCountsOnlyWhatEachCompanyIssuedThisMonth() {
        for (long company : new long[] {10, 10, 11, 12}) {
            service.create(new CreateInvoiceCommand(invoice(company, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL,
                PaymentCondition.CREDIT), UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);
        }
        service.create(new CreateInvoiceCommand(invoice(13, InvoiceStatus.DRAFT, InvoiceReceiptType.CREDITO_FISCAL,
            PaymentCondition.CREDIT), UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);
        jdbc.update("INSERT INTO invoice_usage (company_id, month, issued) SELECT 13, (month - interval '1 month')::date, 9 "
            + "FROM invoice_usage WHERE company_id = 10");

        assertEquals(java.util.Map.of(10L, 2, 11L, 1), quota.issuedThisMonth(java.util.List.of(10L, 11L, 13L)));
    }

    @Test
    void anIssuedInvoiceKeepsItsIssuerAndADraftHasNone() {
        var issuer = new com.sanigest.billing.dtos.integration.InvoiceIssuer("Ferretería Central", "131000009", false,
            new com.sanigest.billing.entity.embeddable.IssuerDetails("Ferretería Central SRL", "Av. Duarte 1", "Santiago", "Santiago", "ventas@central.example"));
        var items = java.util.Map.of(Invoices.PRODUCT, new com.sanigest.billing.dtos.integration.CatalogItem("Resma", ProductType.PRODUCT,
            true, null, new BigDecimal("1000.00"), "BOX"), Invoices.SERVICE, ITEMS.get(Invoices.SERVICE));
        ncfRanges.setRange(10, "B02", 1, 100, LocalDate.parse("2027-12-31"));
        var draft = service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.DRAFT), UUID.randomUUID(), 0, null),
            WITH_TAX_ID, ITEMS, ACTOR);
        assertNull(draft.getIssuerName());
        service.update(new UpdateInvoiceCommand(draft.getId(), draft.getVersion(), cash(10, InvoiceStatus.ISSUED), 0,
            issuer), WITH_TAX_ID, items, ACTOR);
        var issued = service.get(10, draft.getId());
        assertEquals("Ferretería Central", issued.getIssuerName());
        assertEquals("131000009", issued.getIssuerTaxId());
        assertEquals(issuer.details(), issued.getIssuerDetails());
        assertEquals(LocalDate.parse("2027-12-31"), issued.getNcfExpiresOn());
        assertNull(draft.getNcfExpiresOn());
        assertEquals("BOX", issued.getLines().getFirst().getUnit());
        assertNull(issued.getLines().getLast().getUnit());
    }

    @Test
    void aCashInvoiceKeepsItsPaymentAndTheAccountMustBeActiveInTheCompany() {
        var invoice = service.get(10, create(cash(10, InvoiceStatus.ISSUED)).getId());
        assertEquals(com.sanigest.billing.enums.type.PaymentMethod.CASH, invoice.getPaymentMethod());
        assertEquals(Invoices.account(10), invoice.getPaymentAccountId());

        jdbc.update("UPDATE money_accounts SET active = FALSE WHERE company_id = 11");
        try {
            var exception = assertThrows(ServiceException.class, () -> create(cash(11, InvoiceStatus.ISSUED)));
            assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
            assertEquals("paymentAccount: accountInactive", exception.getMessage());
        } finally {
            jdbc.update("UPDATE money_accounts SET active = TRUE WHERE company_id = 11");
        }
    }

    @Test
    void thePlanLimitCountsOnlyIssuedInvoicesAndRejectsTheNextWithoutSpendingAnNcf() {
        create(cash(11, InvoiceStatus.ISSUED));
        var draft = create(cash(10, InvoiceStatus.DRAFT));
        for (int i = 0; i < 2; i++) {
            service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), UUID.randomUUID(), 2), WITH_TAX_ID, ITEMS, ACTOR);
        }
        assertEquals(2, service.issuedThisMonth(10));

        var emit = new UpdateInvoiceCommand(draft.getId(), draft.getVersion(), cash(10, InvoiceStatus.ISSUED), 2);
        var error = assertThrows(ServiceException.class, () -> service.update(emit, WITH_TAX_ID, ITEMS, ACTOR));
        assertEquals(ErrorCode.RESOURCE_EXHAUSTED, error.getCode());
        service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.DRAFT), UUID.randomUUID(), 2), WITH_TAX_ID, ITEMS, ACTOR);

        // After upgrading the plan, the same draft is issued and the numbering continues.
        var issued = service.update(new UpdateInvoiceCommand(draft.getId(), draft.getVersion(),
            cash(10, InvoiceStatus.ISSUED), 3), WITH_TAX_ID, ITEMS, ACTOR);
        assertEquals("B0200000003", issued.getNcf());
        assertEquals(3, service.issuedThisMonth(10));
    }

    @Test
    void simultaneousIssuesNeverExceedThePlan() throws Exception {
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(6)) {
            var results = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i = 0; i < 6; i++) {
                results.add(pool.submit(() -> {
                    try {
                        service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), UUID.randomUUID(), 4),
                            WITH_TAX_ID, ITEMS, ACTOR);
                        return true;
                    } catch (ServiceException exception) {
                        return false;
                    }
                }));
            }
            int issued = 0;
            for (var result : results) if (result.get()) issued++;
            assertEquals(4, issued);
        }
        assertEquals(4, repository.count());
    }

    private Invoice create(InvoiceCommand values) {
        return service.create(new CreateInvoiceCommand(values, UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);
    }

    private static InvoiceQuery query(InvoiceListStatus status, PaymentCondition condition, String text) {
        return new InvoiceQuery(10, 0, 20, text, status, condition, null, null, InvoiceSort.ISSUE_DATE_DESC);
    }

    @Test
    void calculatesAmountsAndSnapshotsCustomerAndProducts() {
        var invoice = create(invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL,
            PaymentCondition.CREDIT));

        assertEquals("FAC-000001", invoice.getNumber());
        assertEquals("B0100000001", invoice.getNcf());
        assertEquals("Comercial Duarte SRL", invoice.getCustomerName());
        assertEquals("131000001", invoice.getCustomerTaxId());
        // 2 × 1000 = 2000, −10% = 200, 18% ITBIS of 1800 = 324; exempt service 500.
        assertEquals(new BigDecimal("2500.00"), invoice.getSubtotal());
        assertEquals(new BigDecimal("200.00"), invoice.getDiscount());
        assertEquals(new BigDecimal("324.00"), invoice.getItbis());
        assertEquals(new BigDecimal("2624.00"), invoice.getTotal());
        assertEquals(PaymentStatus.PENDING, invoice.getPaymentStatus());
        assertEquals(invoice.getTotal(), invoice.getBalance());
        var service = invoice.getLines().get(1);
        assertEquals(ProductType.SERVICE, service.getProductType());
        assertTrue(service.isItbisExempt());
    }

    @Test
    void numbersEveryInvoiceButOnlyIssuedOnesConsumeTheirSeriesNcf() {
        var draft = create(cash(10, InvoiceStatus.DRAFT));
        var finalConsumer = create(cash(10, InvoiceStatus.ISSUED));
        var taxCredit = create(invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL,
            PaymentCondition.CASH));
        var otherCompany = create(cash(11, InvoiceStatus.ISSUED));

        assertEquals("FAC-000001", draft.getNumber());
        assertNull(draft.getNcf());
        assertNull(draft.getPaymentStatus());
        assertEquals(new BigDecimal("0.00"), draft.getBalance());
        assertEquals("FAC-000002", finalConsumer.getNumber());
        assertEquals("B0200000001", finalConsumer.getNcf());
        assertEquals(PaymentStatus.PAID, finalConsumer.getPaymentStatus());
        assertEquals("B0100000001", taxCredit.getNcf());
        assertEquals("FAC-000001", otherCompany.getNumber());
        assertEquals("B0200000001", otherCompany.getNcf());
    }

    /** They share an id: none can overwrite the one already saved or spend another number. */
    @Test
    void simultaneousSubmissionsWithTheSameKeyKeepASingleInvoice() throws Exception {
        var command = new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), UUID.randomUUID());
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            var results = new java.util.ArrayList<java.util.concurrent.Future<Invoice>>();
            for (int i = 0; i < 8; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        return service.create(command, WITH_TAX_ID, ITEMS, ACTOR);
                    } catch (DuplicateIdempotencyKeyException exception) {
                        return service.findByIdempotencyKey(10, command.idempotencyKey()).orElseThrow();
                    }
                }));
            }
            start.countDown();
            for (var result : results) {
                assertEquals(command.invoiceId(), result.get().getId());
                assertEquals("FAC-000001", result.get().getNumber());
                assertEquals("B0200000001", result.get().getNcf());
            }
        }
        assertEquals(1, repository.count());
        assertEquals(0, repository.findById(command.invoiceId()).orElseThrow().getVersion());
    }

    @Test
    void issuingADraftAssignsTheNcfAndThenItIsImmutable() {
        var draft = create(cash(10, InvoiceStatus.DRAFT));

        var issued = service.update(new UpdateInvoiceCommand(draft.getId(), draft.getVersion(),
            cash(10, InvoiceStatus.ISSUED)), WITH_TAX_ID, ITEMS, ACTOR);

        assertEquals("B0200000001", issued.getNcf());
        assertEquals("FAC-000001", issued.getNumber());
        var exception = assertThrows(ServiceException.class,
            () -> service.update(new UpdateInvoiceCommand(draft.getId(),
            issued.getVersion(), cash(10, InvoiceStatus.ISSUED)), WITH_TAX_ID, ITEMS, ACTOR));
        assertEquals(ErrorCode.ALREADY_EXISTS, exception.getCode());
        assertEquals(InvoiceErrors.ALREADY_ISSUED, exception.getMessage());
    }

    @Test
    void aStaleVersionIsAConflict() {
        var draft = create(cash(10, InvoiceStatus.DRAFT));

        var exception = assertThrows(ServiceException.class,
            () -> service.update(new UpdateInvoiceCommand(draft.getId(),
            draft.getVersion() + 1, cash(10, InvoiceStatus.DRAFT)), WITH_TAX_ID, ITEMS, ACTOR));

        assertEquals(ErrorCode.ALREADY_EXISTS, exception.getCode());
        assertEquals(InvoiceErrors.VERSION_CONFLICT, exception.getMessage());
    }

    @Test
    void theSameKeyReturnsTheSameInvoiceWithoutSpendingAnotherNcf() {
        var key = UUID.randomUUID();
        var first = service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), key), WITH_TAX_ID, ITEMS,
            ACTOR);
        var again = service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), key), WITH_TAX_ID, ITEMS,
            ACTOR);

        assertEquals(first.getId(), again.getId());
        assertEquals("B0200000002", create(cash(10, InvoiceStatus.ISSUED)).getNcf());
    }

    @Test
    void withoutAnAuthorizedRangeOnlyDraftsAreSaved() {
        jdbc.update("DELETE FROM ncf_sequences");

        var exception = assertThrows(ServiceException.class, () -> create(cash(10, InvoiceStatus.ISSUED)));

        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertTrue(exception.getMessage().startsWith("receiptType: rangeRequired(series=B02)"), exception.getMessage());
        assertEquals(0, repository.count());
        assertNull(create(cash(10, InvoiceStatus.DRAFT)).getNcf());
    }

    @Test
    void anExhaustedSeriesRejectsTheIssueAndConsumesNothing() {
        jdbc.update("UPDATE ncf_sequences SET last_value = 5, range_end = 5 WHERE company_id = 10 AND series = 'B02'");

        var exception = assertThrows(ServiceException.class, () -> create(cash(10, InvoiceStatus.ISSUED)));

        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertTrue(exception.getMessage().startsWith("receiptType: "), exception.getMessage());
        assertEquals(5L, jdbc.queryForObject("SELECT last_value FROM ncf_sequences WHERE company_id = 10 AND series = 'B02'",
            Long.class));
        assertEquals(0, repository.count());
        assertEquals("FAC-000001", create(cash(10, InvoiceStatus.DRAFT)).getNumber());
    }

    @Test
    void listFiltersAndSummarizesOnlyIssuedInvoices() {
        create(cash(10, InvoiceStatus.DRAFT));
        create(cash(10, InvoiceStatus.ISSUED));
        create(invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT));
        create(cash(11, InvoiceStatus.ISSUED));

        var all = service.list(query(null, null, ""), true, Invoice::getNumber);
        assertEquals(3, all.page().totalElements());
        assertEquals(2, all.totals().count());
        assertEquals(new BigDecimal("5248.00"), all.totals().invoiced());
        assertEquals(new BigDecimal("2624.00"), all.totals().outstanding());
        assertEquals(new BigDecimal("2624.00"), all.totals().collected());

        assertEquals(1, service.list(query(InvoiceListStatus.DRAFT, null, ""), true, Invoice::getNumber)
            .page().totalElements());
        assertEquals(0, service.list(query(InvoiceListStatus.DRAFT, null, ""), true, Invoice::getNumber).totals().count());
        assertEquals(1, service.list(query(null, PaymentCondition.CREDIT, ""), true, Invoice::getNumber)
            .page().totalElements());
        assertEquals(1, service.list(query(InvoiceListStatus.PENDING, null, ""), true, Invoice::getNumber)
            .page().totalElements());
        // Search ignoring accents and case by NCF and by customer.
        assertEquals(1, service.list(query(null, null, "b0100000001"), true, Invoice::getNumber).page().totalElements());
        assertEquals(3, service.list(query(null, null, "DUARTE"), true, Invoice::getNumber).page().totalElements());
        assertNull(service.list(query(null, null, ""), false, Invoice::getNumber).totals());
    }
}
