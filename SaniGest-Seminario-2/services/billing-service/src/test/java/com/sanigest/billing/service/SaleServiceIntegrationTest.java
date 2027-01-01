package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceCommand;
import com.sanigest.billing.dtos.command.RegisterPaymentCommand;
import com.sanigest.billing.dtos.query.SaleQuery;
import com.sanigest.billing.dtos.summary.SaleTotals;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.sort.SaleSort;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.status.PaymentStatus;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.exceptions.SaleErrors;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.PaymentRepository;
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

/** Sales (issued invoices) on a real PostgreSQL: scope, filters, order and totals of the full filter. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class SaleServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate TODAY = LocalDate.parse("2027-01-25");

    @Autowired private InvoiceService invoices;
    @Autowired private ReceivableService receivables;
    @Autowired private SaleService service;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        Invoices.insertAccounts(jdbc);
        paymentRepository.deleteAll();
        invoiceRepository.deleteAll();
        jdbc.update("DELETE FROM invoice_sequences");
        jdbc.update("DELETE FROM ncf_sequences");
        NcfRanges.load(jdbc);
        jdbc.update("DELETE FROM payment_sequences");
    }

    private Invoice create(InvoiceCommand values) {
        return invoices.create(new CreateInvoiceCommand(values, UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);
    }

    private Invoice credit(long companyId) {
        return create(invoice(companyId, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL,
            PaymentCondition.CREDIT));
    }

    private void pay(Invoice invoice, String amount) {
        receivables.register(new RegisterPaymentCommand(invoice.getCompanyId(), invoice.getId(),
            new BigDecimal(amount), LocalDate.parse("2027-01-10"), PaymentMethod.CASH,
            Invoices.account(invoice.getCompanyId()), null, null,
            invoice.getVersion(), UUID.randomUUID()), ACTOR, "Ana", TODAY, "REC-");
    }

    private static SaleQuery query() {
        return new SaleQuery(10, 0, 20, null, null, null, null, null, null, null);
    }

    /** Cash (2624.00 collected), partial credit (1000 of 2624) and outstanding credit; plus a draft and another company. */
    private Invoice[] seed() {
        var cash = create(cash(10, InvoiceStatus.ISSUED));
        var partial = credit(10);
        pay(partial, "1000.00");
        var pending = credit(10);
        create(invoice(10, InvoiceStatus.DRAFT, InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT));
        credit(11);
        return new Invoice[] {cash, partial, pending};
    }

    @Test
    void creditedAmountsAreSubtractedAndAnAnnulledSaleDoesNotCount() {
        create(cash(10, InvoiceStatus.ISSUED));
        var annulled = create(cash(10, InvoiceStatus.ISSUED));
        jdbc.update("UPDATE invoices SET credited = total WHERE id = ?", annulled.getId());
        var partial = create(cash(10, InvoiceStatus.ISSUED));
        jdbc.update("UPDATE invoices SET credited = 624 WHERE id = ?", partial.getId());

        var totals = service.list(query(), invoice -> invoice).totals();
        assertEquals(new BigDecimal("4624.00"), totals.total());
        assertEquals(new BigDecimal("4624.00"), totals.cash());
        assertEquals(2, totals.count());
        assertEquals(new BigDecimal("2312.00"), totals.averageTicket());
    }

    @Test
    void onlyIssuedInvoicesOfTheCompanyWithTotalsOverTheWholeFilter() {
        seed();
        var result = service.list(query(), invoice -> invoice);
        assertEquals(3, result.page().totalElements());
        assertTrue(result.page().items().stream().allMatch(invoice -> invoice.getStatus() == InvoiceStatus.ISSUED));
        assertTrue(result.page().items().stream().allMatch(invoice -> invoice.getCompanyId() == 10));
        assertEquals(new SaleTotals(new BigDecimal("7872.00"), new BigDecimal("2624.00"), new BigDecimal("5248.00"), 3,
            new BigDecimal("2624.00"), new BigDecimal("4248.00")), result.totals());

        // The page has 1 row; the summary still covers all 3.
        var small = service.list(new SaleQuery(10, 0, 1, null, null, null, null, null, null, null), invoice -> invoice);
        assertEquals(1, small.page().items().size());
        assertEquals(3, small.totals().count());
    }

    @Test
    void filtersByConditionStatusDatesCustomerAndText() {
        var created = seed();
        var credit = service.list(new SaleQuery(10, 0, 20, null, null, null, PaymentCondition.CREDIT, null, null, null),
            invoice -> invoice);
        assertEquals(2, credit.page().totalElements());
        assertEquals(new BigDecimal("5248.00"), credit.totals().credit());
        assertEquals(new BigDecimal("0.00"), credit.totals().cash());

        var partial = service.list(new SaleQuery(10, 0, 20, null, null, null, null, PaymentStatus.PARTIAL, null, null),
            Invoice::getId);
        assertEquals(java.util.List.of(created[1].getId()), partial.page().items());

        var outside = service.list(new SaleQuery(10, 0, 20, null, ISSUE_DATE.plusDays(1), null, null, null, null, null),
            invoice -> invoice);
        assertEquals(0, outside.page().totalElements());
        assertEquals(new BigDecimal("0.00"), outside.totals().averageTicket());
        var inside = service.list(new SaleQuery(10, 0, 20, null, ISSUE_DATE, ISSUE_DATE, null, null, null, null),
            invoice -> invoice);
        assertEquals(3, inside.page().totalElements());

        assertEquals(3, service.list(new SaleQuery(10, 0, 20, null, null, null, null, null, CUSTOMER, null),
            invoice -> invoice)
            .page().totalElements());
        assertEquals(0, service.list(new SaleQuery(10, 0, 20, null, null, null, null, null, UUID.randomUUID(), null),
            invoice -> invoice).page().totalElements());
        assertEquals(3, service.list(new SaleQuery(10, 0, 20, "DUARTE", null, null, null, null, null, null),
            invoice -> invoice)
            .page().totalElements());
        assertEquals(1, service.list(new SaleQuery(10, 0, 20, created[2].getNumber(), null, null, null, null, null,
            null), invoice -> invoice).page().totalElements());
    }

    @Test
    void sortsByIssueDateNumberAndTotal() {
        var created = seed();
        var byDate = service.list(query(), Invoice::getNumber).page().items();
        // Same date: descending number.
        assertEquals(java.util.List.of(created[2].getNumber(), created[1].getNumber(), created[0].getNumber()), byDate);
        var ascending = service.list(new SaleQuery(10, 0, 20, null, null, null, null, null, null, SaleSort.ISSUE_DATE_ASC),
            Invoice::getNumber).page().items();
        assertEquals(created[0].getNumber(), ascending.getFirst());
    }

    @Test
    void getReturnsAnIssuedSaleAndHidesDraftsAndOtherCompanies() {
        var sale = credit(10);
        var draft = create(invoice(10, InvoiceStatus.DRAFT, InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT));
        var foreign = credit(11);

        assertEquals(sale.getId(), service.get(10, sale.getId(), Invoice::getId));
        for (var id : new UUID[] {draft.getId(), foreign.getId(), UUID.randomUUID()}) {
            var exception = assertThrows(ServiceException.class, () -> service.get(10, id, invoice -> invoice));
            assertEquals(ErrorCode.NOT_FOUND, exception.getCode());
            assertEquals(SaleErrors.NOT_FOUND, exception.getMessage());
        }
    }
}
