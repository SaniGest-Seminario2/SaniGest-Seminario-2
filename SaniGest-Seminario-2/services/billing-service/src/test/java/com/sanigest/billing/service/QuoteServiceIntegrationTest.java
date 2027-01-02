package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.dtos.command.QuoteCommand;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.integration.SalePrice;
import com.sanigest.billing.dtos.query.QuoteQuery;
import com.sanigest.billing.entity.Quote;
import com.sanigest.billing.entity.embeddable.InvoiceLine;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.status.QuoteStatus;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.ProductType;
import com.sanigest.billing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.billing.exceptions.QuoteErrors;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.ProductUsageRepository;
import com.sanigest.billing.repository.QuoteRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Real persistence in PostgreSQL with the schema of the Flyway migrations. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class QuoteServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate TODAY = ISSUE_DATE;
    private static final LocalDate VALID_UNTIL = TODAY.plusDays(15);

    @Autowired private QuoteService service;
    @Autowired private InvoiceService invoices;
    @Autowired private ProductUsageRepository usage;
    @Autowired private QuoteRepository repository;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void clean() {
        repository.deleteAll();
        jdbc.update("DELETE FROM quote_sequences");
        jdbc.update("DELETE FROM invoice_payments");
        invoiceRepository.deleteAll();
        jdbc.update("DELETE FROM invoice_sequences");
    }

    private static QuoteCommand values(long companyId, LocalDate validUntil) {
        return new QuoteCommand(companyId, CUSTOMER, validUntil, "Entrega incluida", lines());
    }

    private Quote create(long companyId, InvoiceCustomer customer, LocalDate validUntil) {
        return service.create(values(companyId, validUntil), "COT-", TODAY, customer, ITEMS, UUID.randomUUID(), ACTOR);
    }

    private static void assertConflict(String message, Executable call) {
        var exception = assertThrows(ServiceException.class, call);
        assertEquals(ErrorCode.ALREADY_EXISTS, exception.getCode());
        assertEquals(message, exception.getMessage());
    }

    private List<String> listed(QuoteStatus status, String text, LocalDate today) {
        return service.list(new QuoteQuery(10, 0, 20, text, status, today), Quote::getNumber).items();
    }

    @Test
    void numbersAreConsecutivePerCompanyAndSurviveAPrefixChange() {
        assertEquals("COT-000001", create(10, WITH_TAX_ID, VALID_UNTIL).getNumber());
        assertEquals("COT-000001", create(11, WITH_TAX_ID, VALID_UNTIL).getNumber());
        assertEquals("PRE-000002", service.create(values(10, VALID_UNTIL), "PRE-", TODAY, WITH_TAX_ID, ITEMS,
            UUID.randomUUID(), ACTOR).getNumber());
    }

    @Test
    void keepsLinesAndTotalsWithTheSameRuleAsAnInvoice() {
        var quote = service.get(10, create(10, WITH_TAX_ID, VALID_UNTIL).getId());
        // 2000 − 200 + 324 of ITBIS, plus 500 exempt.
        assertEquals(new BigDecimal("2624.00"), quote.getTotal());
        assertEquals("Resma papel carta", quote.getLines().getFirst().getProductName());
        assertEquals(QuoteStatus.OPEN, quote.statusOn(VALID_UNTIL));
        assertEquals(QuoteStatus.EXPIRED, quote.statusOn(VALID_UNTIL.plusDays(1)));
        assertThrows(ServiceException.class, () -> service.get(11, quote.getId()));
    }

    @Test
    void aQuoteUsesItsItemsOnlyInItsCompany() {
        create(10, WITH_TAX_ID, VALID_UNTIL);
        assertTrue(usage.isInUse(10, PRODUCT));
        assertFalse(usage.isInUse(11, PRODUCT));
        assertFalse(usage.isInUse(10, UUID.randomUUID()));
    }

    @Test
    void theSameKeyDoesNotCreateTwoQuotes() {
        UUID key = UUID.randomUUID();
        var first = service.create(values(10, VALID_UNTIL), "COT-", TODAY, WITH_TAX_ID, ITEMS, key, ACTOR);
        assertThrows(DuplicateIdempotencyKeyException.class,
            () -> service.create(values(10, VALID_UNTIL), "COT-", TODAY, WITH_TAX_ID, ITEMS, key, ACTOR));
        assertEquals(first.getId(), service.findByIdempotencyKey(10, key).orElseThrow().getId());
    }

    @Test
    void listsByStatusSeparatingExpiredOnes() {
        create(10, WITH_TAX_ID, VALID_UNTIL);
        create(10, WITHOUT_TAX_ID, TODAY);
        var rejected = create(10, WITH_TAX_ID, TODAY);
        service.changeStatus(10, rejected.getId(), rejected.getVersion(), true, ACTOR);
        create(11, WITH_TAX_ID, VALID_UNTIL);
        var tomorrow = TODAY.plusDays(1);

        assertEquals(List.of("COT-000003", "COT-000002", "COT-000001"), listed(null, "", tomorrow));
        assertEquals(List.of("COT-000001"), listed(QuoteStatus.OPEN, "", tomorrow));
        assertEquals(List.of("COT-000002"), listed(QuoteStatus.EXPIRED, "", tomorrow));
        assertEquals(List.of("COT-000003"), listed(QuoteStatus.REJECTED, "", tomorrow));
        assertEquals(List.of("COT-000002"), listed(null, "angel", tomorrow));
        assertEquals(List.of(), listed(null, "%", tomorrow));
    }

    @Test
    void theDraftKeepsWhichPriceListGaveThePrice() {
        var command = values(10, VALID_UNTIL);
        var wholesale = new SalePrice(new BigDecimal("900.00"), UUID.randomUUID(), "Mayoristas");
        var quote = service.create(command.withLines(InvoiceLineCommand.withUnitPrices(command.lines(), Map.of(PRODUCT, wholesale))),
            "COT-", TODAY, WITH_TAX_ID, ITEMS, UUID.randomUUID(), ACTOR);

        var draft = invoices.get(10, service.convert(10, quote.getId(), quote.getVersion(), VALID_UNTIL, ACTOR).getInvoiceId());

        assertEquals(wholesale, service.getQuotedPrices(10, quote.getId()).get(PRODUCT));
        assertEquals(wholesale, InvoiceLine.prices(draft.getLines()).get(PRODUCT));
    }

    /** Also if the catalog's box holds another quantity by then. */
    @Test
    void theDraftKeepsTheUnitOfEachLine() {
        var command = values(10, VALID_UNTIL);
        var inBoxes = command.lines().stream().map(line -> line.productId().equals(PRODUCT) ? line.withUnit("BOX", new BigDecimal("12")) : line)
            .toList();
        var quote = service.create(command.withLines(inBoxes), "COT-", TODAY, WITH_TAX_ID, ITEMS, UUID.randomUUID(), ACTOR);

        var line = invoices.get(10, service.convert(10, quote.getId(), quote.getVersion(), VALID_UNTIL, ACTOR).getInvoiceId()).getLines().getFirst();

        assertEquals("BOX", line.getUnit());
        assertEquals(new BigDecimal("12.000000"), line.getUnitFactor());
        assertEquals(new BigDecimal("1000.00"), line.getUnitPrice());
    }

    @Test
    void theDraftKeepsThePriceSetByHandAndTheOneItReplaced() {
        var command = values(10, VALID_UNTIL);
        var manual = command.lines().stream().map(line -> line.withManualPrice(null)).toList();
        var own = SalePrice.own(new BigDecimal("1200.00"));
        var quote = service.create(command.withLines(InvoiceLineCommand.withUnitPrices(manual, Map.of(PRODUCT, own))),
            "COT-", TODAY, WITH_TAX_ID, ITEMS, UUID.randomUUID(), ACTOR);

        var draft = invoices.get(10, service.convert(10, quote.getId(), quote.getVersion(), VALID_UNTIL, ACTOR).getInvoiceId());

        assertEquals(own, InvoiceLine.prices(draft.getLines()).get(PRODUCT));
        assertEquals(new BigDecimal("1000.00"), draft.getLines().getFirst().getUnitPrice());
        assertEquals(new BigDecimal("1200.00"), draft.getLines().getFirst().getOriginalPrice());
    }

    @Test
    void convertsOnceIntoADraftWithTheQuotedPrices() {
        var quote = create(10, WITH_TAX_ID, VALID_UNTIL);
        var converted = service.convert(10, quote.getId(), quote.getVersion(), VALID_UNTIL, ACTOR);
        assertEquals(QuoteStatus.INVOICED, converted.getStatus());
        assertEquals("FAC-000001", converted.getInvoiceNumber());

        var draft = invoices.get(10, converted.getInvoiceId());
        assertEquals(InvoiceStatus.DRAFT, draft.getStatus());
        assertEquals(InvoiceReceiptType.CREDITO_FISCAL, draft.getReceiptType());
        assertEquals(VALID_UNTIL, draft.getIssueDate());
        assertEquals("Entrega incluida", draft.getNotes());
        assertEquals(quote.getTotal(), draft.getTotal());
        assertEquals(quote.getId(), draft.getQuoteId());
        assertEquals("COT-000001", draft.getQuoteNumber());
        assertEquals(new BigDecimal("1000.00"), service.getQuotedPrices(10, quote.getId()).get(PRODUCT).unitPrice());

        // Repeating it with the previous version (after a 504) returns the same invoice.
        assertEquals(draft.getId(), service.convert(10, quote.getId(), 0, VALID_UNTIL, ACTOR).getInvoiceId());
        assertEquals(1, invoiceRepository.count());
        assertConflict(QuoteErrors.INVOICED, () -> service.changeStatus(10, quote.getId(), converted.getVersion(), true, ACTOR));
        assertConflict(QuoteErrors.INVOICED, () -> service.update(quote.getId(), converted.getVersion(),
            values(10, VALID_UNTIL), TODAY, WITH_TAX_ID, ITEMS, ACTOR));
    }

    @Test
    void aCustomerWithoutTaxIdGetsAConsumerInvoice() {
        var quote = create(10, WITHOUT_TAX_ID, VALID_UNTIL);
        var converted = service.convert(10, quote.getId(), quote.getVersion(), TODAY, ACTOR);
        assertEquals(InvoiceReceiptType.CONSUMIDOR_FINAL, invoices.get(10, converted.getInvoiceId()).getReceiptType());
    }

    @Test
    void simultaneousConversionsCreateASingleInvoice() throws Exception {
        var quote = create(10, WITH_TAX_ID, VALID_UNTIL);
        try (var pool = Executors.newFixedThreadPool(4)) {
            java.util.concurrent.Callable<UUID> convert = () -> service.convert(10, quote.getId(), quote.getVersion(), TODAY, ACTOR)
                .getInvoiceId();
            var results = pool.invokeAll(java.util.Collections.nCopies(4, convert));
            var ids = new java.util.HashSet<UUID>();
            for (var result : results) ids.add(result.get());
            assertEquals(1, ids.size());
        }
        assertEquals(1, invoiceRepository.count());
    }

    @Test
    void anExpiredQuoteIsNotConvertedUntilItIsExtendedWithTodaysPrices() {
        var quote = create(10, WITH_TAX_ID, TODAY);
        var tomorrow = TODAY.plusDays(1);
        assertConflict(QuoteErrors.EXPIRED,
            () -> service.convert(10, quote.getId(), quote.getVersion(), tomorrow, ACTOR));
        assertEquals(0, invoiceRepository.count());

        var extended = service.update(quote.getId(), quote.getVersion(), values(10, VALID_UNTIL), tomorrow, WITH_TAX_ID,
            Map.of(PRODUCT, new CatalogItem("Resma A4", ProductType.PRODUCT, true), SERVICE, ITEMS.get(SERVICE)), ACTOR);
        assertEquals(tomorrow, extended.getIssueDate());
        assertEquals("Resma A4", extended.getLines().getFirst().getProductName());
        assertNotNull(service.convert(10, quote.getId(), extended.getVersion(), tomorrow, ACTOR).getInvoiceId());
    }

    @Test
    void aRejectedQuoteMustBeReopened() {
        var quote = create(10, WITH_TAX_ID, VALID_UNTIL);
        assertConflict(QuoteErrors.NOT_REJECTED, () -> service.changeStatus(10, quote.getId(), quote.getVersion(), false, ACTOR));
        var rejected = service.changeStatus(10, quote.getId(), quote.getVersion(), true, ACTOR);
        assertConflict(QuoteErrors.VERSION_CONFLICT,
            () -> service.changeStatus(10, quote.getId(), quote.getVersion(), false, ACTOR));
        assertConflict(QuoteErrors.REJECTED,
            () -> service.convert(10, quote.getId(), rejected.getVersion(), TODAY, ACTOR));
        assertEquals(QuoteStatus.OPEN, service.changeStatus(10, quote.getId(), rejected.getVersion(), false, ACTOR).getStatus());
    }

    @Test
    void theDatabaseRejectsAnInvoicedQuoteWithoutItsInvoice() {
        var quote = create(10, WITH_TAX_ID, VALID_UNTIL);
        assertThrows(DataIntegrityViolationException.class,
            () -> jdbc.update("UPDATE quotes SET status = 'INVOICED' WHERE id = ?", quote.getId()));
    }
}
