package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.CashPayment;
import com.sanigest.billing.dtos.command.CreateCreditNoteCommand;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.dtos.command.RegisterPaymentCommand;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.integration.InvoiceIssuer;
import com.sanigest.billing.dtos.report.Report607;
import com.sanigest.billing.dtos.report.Report607.Kind;
import com.sanigest.billing.dtos.report.Report607.Problem;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.embeddable.It1Entries;
import com.sanigest.billing.entity.embeddable.SaleTaxes;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.type.IncomeType;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.enums.type.VoidType;
import com.sanigest.billing.exceptions.InvoiceErrors;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.sequence.NcfSequence;
import com.sanigest.billing.support.Invoices;
import com.sanigest.billing.utils.export.TaxReportFile;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** The 607 and the 608 with a real PostgreSQL, down to the file's lines. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class SalesTaxReportIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final YearMonth NOVEMBER = YearMonth.parse("2026-11");
    private static final YearMonth DECEMBER = YearMonth.parse("2026-12");
    private static final LocalDate TODAY = LocalDate.parse("2026-12-25");
    private static final String RNC = "401007551";
    private static final InvoiceIssuer TRADITIONAL = new InvoiceIssuer("Ferretería Central", RNC, false);
    private static final InvoiceIssuer ELECTRONIC = new InvoiceIssuer("Ferretería Central", RNC, true);

    @Autowired private SalesTaxReportService reports;
    @Autowired private SalesIt1Service it1;
    @Autowired private InvoiceService invoices;
    @Autowired private CreditNoteService notes;
    @Autowired private ReceivableService receivables;
    @Autowired private VoidedRangeService voids;
    @Autowired private NcfSequence sequences;
    @Autowired private InvoiceRepository repository;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        Invoices.insertAccounts(jdbc);
        for (var table : List.of("invoice_payments", "payment_sequences", "credit_note_lines", "credit_notes",
                "credit_note_sequences", "it1_drafts", "electronic_simulations", "electronic_invoices")) {
            jdbc.update("DELETE FROM " + table);
        }
        repository.deleteAll();
        for (var table : List.of("invoice_sequences", "ncf_sequences", "ncf_voids", "invoice_usage", "outbox_events")) {
            jdbc.update("DELETE FROM " + table);
        }
        NcfRanges.load(jdbc);
    }

    /** The other classes delete the invoices: a note would hold them back. */
    @AfterEach
    void removeNotes() {
        clean();
    }

    /** A product at {@code price} with 18% ITBIS. Paid with {@code method}, or on credit if it is {@code null}. */
    private Invoice issue(InvoiceReceiptType type, InvoiceCustomer customer, String date, String price, PaymentMethod method,
            InvoiceIssuer issuer) {
        return issue(type, customer, date, price, method, issuer, null, null);
    }

    private Invoice issue(InvoiceReceiptType type, InvoiceCustomer customer, String date, String price, PaymentMethod method,
            InvoiceIssuer issuer, IncomeType incomeType, SaleTaxes taxes) {
        var issueDate = LocalDate.parse(date);
        var condition = method == null ? PaymentCondition.CREDIT : PaymentCondition.CASH;
        return invoices.create(new CreateInvoiceCommand(new InvoiceCommand(10, CUSTOMER, type, condition, issueDate,
            method == null ? issueDate.plusDays(30) : null, null, InvoiceStatus.ISSUED,
            List.of(new InvoiceLineCommand(PRODUCT, BigDecimal.ONE, new BigDecimal(price), BigDecimal.ZERO, new BigDecimal("18"),
                false)),
            method == null ? null : new CashPayment(method, account(10), null), incomeType, taxes, null), UUID.randomUUID(), 0, issuer), customer,
            ITEMS, ACTOR);
    }

    private Invoice business(String date, String price, PaymentMethod method) {
        return issue(InvoiceReceiptType.CREDITO_FISCAL, WITH_TAX_ID, date, price, method, TRADITIONAL);
    }

    private Invoice consumer(String date, String price, PaymentMethod method) {
        return issue(InvoiceReceiptType.CONSUMIDOR_FINAL, WITHOUT_TAX_ID, date, price, method, TRADITIONAL);
    }

    /** Credits the whole invoice. */
    private void credit(Invoice invoice, CashPayment refund) {
        notes.create(new CreateCreditNoteCommand(10, invoice.getId(), invoice.getVersion(), "Devolución", false,
            List.of(new CreateCreditNoteCommand.Line(0, BigDecimal.ONE)), refund, UUID.randomUUID()), TRADITIONAL, ACTOR,
            "Ana", TODAY);
    }

    private void collect(Invoice invoice, String amount, String date, String isr, String itbis) {
        receivables.register(new RegisterPaymentCommand(10, invoice.getId(), new BigDecimal(amount), LocalDate.parse(date),
            PaymentMethod.TRANSFER, account(10), "TRX-1", null, repository.findById(invoice.getId()).orElseThrow().getVersion(),
            UUID.randomUUID(), new BigDecimal(isr), new BigDecimal(itbis)), ACTOR, "Ana", TODAY, "REC-");
    }

    private static List<String> lines(Report607 report) {
        return List.of(TaxReportFile.of(report).content().split("\r\n"));
    }

    private static void assertMoney(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), () -> expected + " ≠ " + actual);
    }

    @Test
    void theInvoicesOfTheMonthAreWrittenWithTheirPaymentForm() {
        business("2026-11-30", "900", PaymentMethod.CASH);
        business("2026-12-01", "1000", PaymentMethod.CARD);
        business("2026-12-02", "2000", null);
        business("2026-12-31", "3000", PaymentMethod.CHECK);

        var report = reports.buildSalesReport(10, DECEMBER, RNC);

        assertEquals(List.of("607|401007551|202612|3",
            "131000001|1|B0100000002||1|20261201||1000.00|180.00||||||||||1180.00||||",
            "131000001|1|B0100000003||1|20261202||2000.00|360.00|||||||||||2360.00|||",
            "131000001|1|B0100000004||1|20261231||3000.00|540.00|||||||||3540.00|||||"), lines(report));
        assertEquals("DGII_F_607_401007551_202612.TXT", TaxReportFile.of(report).name());
        assertFalse(TaxReportFile.of(report).content().endsWith("\n"));
        assertMoney("6000", report.totals().invoiced());
        assertMoney("1080", report.totals().itbis());
        assertTrue(reports.buildSalesReport(11, DECEMBER, RNC).rows().isEmpty());
    }

    @Test
    void smallConsumerInvoicesAreOnlySummedAndLargeOnesNeedTheCustomer() {
        consumer("2026-12-05", "1000", PaymentMethod.CASH);
        consumer("2026-12-06", "500", PaymentMethod.CARD);
        // 211,864.41 + 18 % = 250,000.00
        var rejected = assertThrows(ServiceException.class, () -> consumer("2026-12-07", "211864.41", PaymentMethod.TRANSFER));
        assertEquals(InvoiceErrors.BUYER_REQUIRED, rejected.getMessage());
        var large = issue(InvoiceReceiptType.CONSUMIDOR_FINAL, WITH_TAX_ID, "2026-12-07", "211864.41", PaymentMethod.TRANSFER,
            TRADITIONAL);
        assertTrue(reports.buildSalesReport(10, DECEMBER, RNC).rows().getFirst().problems().isEmpty());
        // Issued before it was required.
        jdbc.update("UPDATE invoices SET customer_tax_id = NULL WHERE id = ?", large.getId());

        var report = reports.buildSalesReport(10, DECEMBER, RNC);

        assertEquals(1, report.rows().size());
        assertEquals("B0200000003", report.rows().getFirst().ncf());
        assertEquals(List.of(Problem.TAX_ID), report.rows().getFirst().problems());
        assertEquals(List.of("607|401007551|202612|0"), lines(report), "the row with a problem does not go in the file");
        assertEquals(2, report.consumer().count());
        assertMoney("1500", report.consumer().amount());
        assertMoney("270", report.consumer().itbis());
        assertMoney("1180", report.consumer().paymentForms().cash());
        assertMoney("590", report.consumer().paymentForms().card());
    }

    @Test
    void creditNotesSubtractAndOnlyNeedTheCustomerWhenTheInvoiceDid() {
        credit(business("2026-12-01", "1000", null), CashPayment.NONE);
        credit(consumer("2026-12-02", "500", PaymentMethod.CASH), paid(10));

        var report = reports.buildSalesReport(10, DECEMBER, RNC);

        assertEquals(List.of("607|401007551|202612|3",
            "131000001|1|B0100000001||1|20261201||1000.00|180.00|||||||||||1180.00|||",
            "131000001|1|B0400000001|B0100000001|1|20261225||1000.00|180.00|||||||||||1180.00|||",
            "||B0400000002|B0200000001|1|20261225||500.00|90.00||||||||590.00||||||"), lines(report));
        assertMoney("-500", report.totals().invoiced());
        assertMoney("-90", report.totals().itbis());
    }

    @Test
    void theIncomeTypeTheTipAndOtherTaxesHaveTheirOwnColumns() {
        credit(issue(InvoiceReceiptType.CREDITO_FISCAL, WITH_TAX_ID, "2026-12-01", "1000", null, TRADITIONAL, IncomeType.RENTAL,
            taxes("10.00", "20.00", "100.00")), CashPayment.NONE);
        issue(InvoiceReceiptType.CREDITO_FISCAL, WITH_TAX_ID, "2026-12-02", "500", PaymentMethod.CASH, TRADITIONAL,
            IncomeType.ASSET_SALE, taxes("0", "0", "50.00"));
        issue(InvoiceReceiptType.CONSUMIDOR_FINAL, WITHOUT_TAX_ID, "2026-12-03", "100", PaymentMethod.CASH, TRADITIONAL, null,
            taxes("0", "2.00", "10.00"));

        var report = reports.buildSalesReport(10, DECEMBER, RNC);

        assertEquals(List.of("607|401007551|202612|3",
            "131000001|1|B0100000001||4|20261201||1000.00|180.00|||||10.00|20.00|100.00||||1310.00|||",
            "131000001|1|B0100000002||5|20261202||500.00|90.00|||||||50.00|640.00||||||",
            "131000001|1|B0400000001|B0100000001|4|20261225||1000.00|180.00|||||10.00|20.00|100.00||||1310.00|||"),
            lines(report));
        // The note subtracts the whole first invoice.
        assertMoney("500", report.totals().invoiced());
        assertMoney("0", report.totals().taxes().otherTaxes());
        assertMoney("50", report.totals().taxes().legalTip());
        assertMoney("100", report.consumer().amount());
        assertMoney("2", report.consumer().taxes().otherTaxes());
        assertMoney("10", report.consumer().taxes().legalTip());
        assertMoney("130", report.consumer().paymentForms().cash());
    }

    @Test
    void anInvoiceIsSentAgainInTheMonthItsCustomerWithheld() {
        var november = business("2026-11-10", "1000", null);
        var small = consumer("2026-11-11", "1000", null);
        var december = business("2026-12-03", "2000", null);
        collect(november, "100", "2026-12-10", "20", "0");
        collect(november, "200", "2026-12-20", "0", "54");
        collect(small, "100", "2026-12-12", "10", "0");
        collect(december, "100", "2026-12-04", "0", "0");

        var report = reports.buildSalesReport(10, DECEMBER, RNC);

        assertEquals(List.of(Kind.WITHHOLDING, Kind.INVOICE), report.rows().stream().map(Report607.Row::kind).toList());
        assertEquals("131000001|1|B0100000001||1|20261110|20261220|1000.00|180.00|54.00||20.00||||||||1180.00|||",
            lines(report).get(1));
        assertMoney("2000", report.totals().invoiced());
        assertMoney("20", report.totals().withheld().isr());
        assertMoney("54", report.totals().withheld().itbis());
        assertMoney("30", report.withheld().isr());
        assertNull(report.rows().getLast().withheldOn());
        assertEquals(0, report.consumer().count());
        assertEquals("", lines(reports.buildSalesReport(10, NOVEMBER, RNC)).get(1).split("\\|")[6],
            "in November nothing was withheld yet");
    }

    @Test
    void electronicReceiptsAndDraftsAreOnlyCounted() {
        sequences.setRange(10, "E31", 1, 100, null);
        var electronic = issue(InvoiceReceiptType.CREDITO_FISCAL, WITH_TAX_ID, "2026-12-01", "1000", null, ELECTRONIC);
        collect(electronic, "100", "2026-12-10", "20", "0");
        invoices.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.DRAFT), UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);

        var report = reports.buildSalesReport(10, DECEMBER, RNC);

        assertTrue(report.rows().isEmpty());
        assertEquals(1, report.electronic());
        assertEquals(1, report.drafts());
        assertMoney("0", report.totals().withheld().isr());
        assertMoney("20", report.withheld().isr());
    }

    @Test
    void the608ListsEachVoidedNumberOfTheMonth() {
        sequences.setRange(10, "B02", 1, 100, null);
        sequences.setRange(10, "E31", 1, 100, null);
        voids.create(10, "B02", 1, 2, "Talonario perdido", VoidType.LOST_OR_STOLEN, null, ACTOR, "Ana");
        voids.create(10, "B02", 3, 9, "Sin tipo", null, null, ACTOR, "Ana");
        voids.create(10, "B02", 10, 10, "Del mes siguiente", VoidType.SEQUENCE_ERROR, null, ACTOR, "Ana");
        voids.create(10, "E31", 91, 100, "Electrónicos", null, RNC, ACTOR, "Ana");
        // November 30 at 23:30 in Santo Domingo; the third one, December 1 at 00:00.
        jdbc.update("UPDATE ncf_voids SET created_at = '2026-12-01T03:30:00Z'");
        jdbc.update("UPDATE ncf_voids SET created_at = '2026-12-01T04:00:00Z' WHERE from_number = 10");

        var report = reports.buildVoidedReport(10, NOVEMBER, RNC);

        assertEquals(2, report.ranges().size());
        assertEquals(2, report.records());
        var file = TaxReportFile.of(report);
        assertEquals("DGII_F_608_401007551_202611.TXT", file.name());
        assertEquals("608|401007551|202611|2\r\nB0200000001|20261130|10\r\nB0200000002|20261130|10", file.content());
        assertEquals(LocalDate.parse("2026-12-01"),
            reports.buildVoidedReport(10, DECEMBER, RNC).ranges().getFirst().voidedOn());
    }

    private Invoice sell(String date, String price, String rate, IncomeType incomeType) {
        return sell(InvoiceReceiptType.CREDITO_FISCAL, date, price, rate, rate.equals("0"), incomeType);
    }

    private Invoice sell(InvoiceReceiptType type, String date, String price, String rate, boolean exempt) {
        return sell(type, date, price, rate, exempt, null);
    }

    private Invoice sell(InvoiceReceiptType type, String date, String price, String rate, boolean exempt,
            IncomeType incomeType) {
        var issueDate = LocalDate.parse(date);
        return invoices.create(new CreateInvoiceCommand(new InvoiceCommand(10, CUSTOMER, type,
            PaymentCondition.CREDIT, issueDate, issueDate.plusDays(30), null, InvoiceStatus.ISSUED,
            List.of(new InvoiceLineCommand(PRODUCT, BigDecimal.ONE, new BigDecimal(price), BigDecimal.ZERO, new BigDecimal(rate),
                exempt)), null, incomeType, null, null), UUID.randomUUID(), 0, TRADITIONAL), WITH_TAX_ID, ITEMS, ACTOR);
    }

    @Test
    void theIt1SplitsTheSalesByReceiptIncomeAndRateWithElectronicOnes() {
        sell("2026-12-02", "1000", "18", null);
        sell("2026-12-03", "500", "16", null);
        sell("2026-12-04", "300", "0", IncomeType.RENTAL);
        sell("2026-12-05", "2000", "18", IncomeType.ASSET_SALE);
        sequences.setRange(10, "E32", 1, 100, null);
        issue(InvoiceReceiptType.CONSUMIDOR_FINAL, WITHOUT_TAX_ID, "2026-12-06", "100", PaymentMethod.CASH, ELECTRONIC);
        sell("2026-11-30", "9999", "18", null);

        var sales = it1.getSales(10, DECEMBER);

        assertEquals(4, sales.fiscalCredit().count());
        assertMoney("3800", sales.fiscalCredit().amount());
        assertEquals(1, sales.consumer().count());
        assertMoney("1100", sales.bases().taxed18());
        assertMoney("500", sales.bases().taxed16());
        assertMoney("2000", sales.bases().assetSales());
        assertMoney("300", sales.bases().exempt());
        assertMoney("638", sales.bases().itbis());
        assertMoney("118", sales.paymentForms().cash());
        assertMoney("1600", sales.income().get(IncomeType.OPERATIONS));
        assertMoney("300", sales.income().get(IncomeType.RENTAL));
        assertEquals(3, sales.income().size());
        assertEquals(0, it1.getSales(11, DECEMBER).fiscalCredit().count());
    }

    @Test
    void theIt1SeparatesSpecialRegimesAndTheState() {
        sell("2026-12-02", "1000", "18", null);
        sell(InvoiceReceiptType.GUBERNAMENTAL, "2026-12-03", "400", "18", false);
        var special = sell(InvoiceReceiptType.REGIMEN_ESPECIAL, "2026-12-04", "300", "0", false);
        sell(InvoiceReceiptType.REGIMEN_ESPECIAL, "2026-12-05", "50", "0", true);
        assertTrue(special.getNcf().startsWith("B14"));

        var sales = it1.getSales(10, DECEMBER);
        assertEquals(1, sales.fiscalCredit().count());
        assertEquals(2, sales.specialRegime().count());
        assertMoney("350", sales.specialRegime().amount());
        assertMoney("400", sales.government().amount());
        assertMoney("1400", sales.bases().taxed18());
        assertMoney("300", sales.bases().byDestination());
        assertMoney("50", sales.bases().exempt());
        assertEquals(4, reports.buildSalesReport(10, DECEMBER, RNC).rows().size());

        credit(special, CashPayment.NONE);
        assertMoney("0", it1.getSales(10, DECEMBER).bases().byDestination());
    }

    @Test
    void aSpecialRegimeIsInvoicedWithoutItbis() {
        var errors = new com.sanigest.validation.ValidationErrors();
        var command = com.sanigest.billing.support.Invoices.invoice(10, InvoiceStatus.ISSUED,
            InvoiceReceiptType.REGIMEN_ESPECIAL,
            PaymentCondition.CREDIT);
        com.sanigest.billing.policy.InvoicePolicy.validate(command, errors);
        assertTrue(errors.details().startsWith("lines[0].itbisRate: specialRegimeRate"));
    }

    @Test
    void aLateCreditNoteDoesNotReduceTheIt1Bases() {
        credit(sell("2026-12-02", "1000", "18", null), CashPayment.NONE);
        credit(sell("2026-10-01", "400", "18", null), CashPayment.NONE);
        sell("2026-12-10", "700", "18", null);

        var sales = it1.getSales(10, DECEMBER);

        assertEquals(2, sales.creditNotes().count());
        assertMoney("1400", sales.creditNotes().amount());
        assertEquals(1, sales.lateCreditNotes().count());
        assertMoney("400", sales.lateCreditNotes().amount());
        assertMoney("700", sales.bases().taxed18());
        assertMoney("126", sales.bases().itbis());
        assertMoney("700", sales.income().get(IncomeType.OPERATIONS));
    }

    @Test
    void theIt1TakesWhatTheCustomersWithheldInTheMonth() {
        collect(sell("2026-11-05", "1000", "18", null), "1180", "2026-12-15", "0", "54");
        assertMoney("54", it1.getSales(10, DECEMBER).itbisWithheld());
        assertMoney("0", it1.getSales(10, NOVEMBER).itbisWithheld());
    }

    @Test
    void theDraftIsReplacedAndItsCreditCarriesToTheNextMonth() {
        it1.save(10, NOVEMBER, entries("10", "80"), ACTOR);
        it1.save(10, NOVEMBER, entries("20", "75.50"), ACTOR);

        var november = it1.getSales(10, NOVEMBER);
        assertMoney("20", november.draft().getEntries().importItbis());
        assertNull(november.carriedCredit());
        var december = it1.getSales(10, DECEMBER);
        assertNull(december.draft());
        assertMoney("75.50", december.carriedCredit());
        assertNull(it1.getSales(11, DECEMBER).carriedCredit());
    }

    private static It1Entries entries(String importItbis, String newCredit) {
        return new It1Entries(new BigDecimal(importItbis), null, 0, null, null, null, null, null, null, null, null,
            new BigDecimal(newCredit));
    }
}
