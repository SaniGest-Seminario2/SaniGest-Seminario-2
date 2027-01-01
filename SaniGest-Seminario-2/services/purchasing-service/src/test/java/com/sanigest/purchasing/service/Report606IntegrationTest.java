package com.sanigest.purchasing.service;

import static com.sanigest.purchasing.support.PurchaseCommands.ACCOUNT;
import static com.sanigest.purchasing.support.PurchaseCommands.PAID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.sanigest.purchasing.config.PostgreSqlTestConfig;
import com.sanigest.purchasing.dtos.command.CashPayment;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.ExpenseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.dtos.command.RegisterSupplierPaymentCommand;
import com.sanigest.purchasing.dtos.command.WithholdingCommand;
import com.sanigest.purchasing.dtos.report.Report606;
import com.sanigest.purchasing.dtos.report.Report606.Kind;
import com.sanigest.purchasing.dtos.report.Report606.Problem;
import com.sanigest.purchasing.dtos.report.Report606.Reason;
import com.sanigest.purchasing.dtos.report.Report606.Row;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.entity.embeddable.AddedTaxes;
import com.sanigest.purchasing.entity.embeddable.PurchaseTaxes;
import com.sanigest.purchasing.enums.category.ExpenseCategory;
import com.sanigest.purchasing.enums.category.WithholdingConcept;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.enums.type.ReceiptType;
import com.sanigest.purchasing.enums.type.SupplierNoteKind;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierNoteRepository;
import com.sanigest.purchasing.repository.SupplierPaymentRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.support.SupplierCommands;
import com.sanigest.purchasing.utils.export.Report606File;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** The 606 in a real PostgreSQL: which rows each month carries, their dates and withholdings, and the file. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class Report606IntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final String OWN = "401007551";
    private static final String COMPANY = "101000001";
    private static final String PERSON = "00100000001";
    private static final YearMonth OCTOBER = YearMonth.parse("2026-10");
    private static final YearMonth NOVEMBER = YearMonth.parse("2026-11");
    private static final LocalDate TODAY = LocalDate.parse("2026-12-20");

    @Autowired private Report606Service reports;
    @Autowired private PurchaseService purchases;
    @Autowired private PayableService payables;
    @Autowired private SupplierNoteService notes;
    @Autowired private PurchaseRepository purchaseRepository;
    @Autowired private SupplierPaymentRepository paymentRepository;
    @Autowired private SupplierNoteRepository noteRepository;
    @Autowired private SupplierRepository suppliers;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void reset() {
        noteRepository.deleteAll();
        paymentRepository.deleteAll();
        purchaseRepository.deleteAll();
        suppliers.deleteAll();
        for (var table : List.of("purchase_sequences", "supplier_payment_sequences", "supplier_note_sequences")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("TRUNCATE outbox_events");
    }

    private UUID supplier(long companyId, String taxId) {
        return suppliers.save(Supplier.create(SupplierCommands.cash(companyId, taxId), ACTOR)).getId();
    }

    /** Fees of 1,000.00 + 180.00 of ITBIS; in cash, paid with cash. */
    private Purchase fees(UUID supplier, String ncf, String date, PaymentCondition condition, PurchaseStatus status) {
        return fees(supplier, ncf, date, condition, status, PurchaseTaxes.NONE);
    }

    private Purchase fees(UUID supplier, String ncf, String date, PaymentCondition condition, PurchaseStatus status,
            PurchaseTaxes taxes) {
        var day = LocalDate.parse(date);
        boolean credit = condition == PaymentCondition.CREDIT;
        return purchases.create(new CreatePurchaseCommand(new PurchaseCommand(10, PurchaseType.EXPENSE, supplier, day, null,
            ncf == null ? ReceiptType.OTRO : ReceiptType.CREDITO_FISCAL, ncf, condition, credit ? day.plusDays(30) : null,
            null, status, List.of(), null, null, null,
            new ExpenseCommand(ExpenseCategory.PROFESSIONAL_SERVICES, "Asesoría", new BigDecimal("1000.00"),
                new BigDecimal("18")), credit ? null : PAID, null, null, WithholdingCommand.NONE, taxes, null), UUID.randomUUID()),
            Map.of(), ACTOR);
    }

    private Purchase credit(UUID supplier, String ncf, String date) {
        return fees(supplier, ncf, date, PaymentCondition.CREDIT, PurchaseStatus.REGISTERED);
    }

    private Purchase cash(UUID supplier, String ncf, String date) {
        return fees(supplier, ncf, date, PaymentCondition.CASH, PurchaseStatus.REGISTERED);
    }

    private void pay(Purchase purchase, String amount, String date, SupplierPaymentMethod method,
        WithholdingCommand withholding) {
        long version = purchases.get(10, purchase.getId()).getVersion();
        payables.register(new RegisterSupplierPaymentCommand(10, purchase.getId(), new BigDecimal(amount),
            LocalDate.parse(date),
            method, ACCOUNT, method.requiresReference() ? "TR-1" : null, null, version, UUID.randomUUID(), withholding),
            EnumSet.allOf(PurchaseType.class), ACTOR, "Ana", TODAY);
    }

    private void note(Purchase purchase, SupplierNoteKind kind, String ncf, String date, CashPayment settlement) {
        note(purchase, kind, ncf, date, AddedTaxes.NONE, settlement);
    }

    private void note(Purchase purchase, SupplierNoteKind kind, String ncf, String date, AddedTaxes taxes,
        CashPayment settlement) {
        long version = purchases.get(10, purchase.getId()).getVersion();
        notes.register(new RegisterSupplierNoteCommand(10, purchase.getId(), version, kind, ncf, LocalDate.parse(date),
            "Ajuste",
            BigDecimal.ZERO, new BigDecimal("100.00"), new BigDecimal("18.00"), taxes, List.of(), settlement, UUID.randomUUID(), null, false),
            ACTOR, "Ana", TODAY);
    }

    private static WithholdingCommand withhold(String base) {
        return new WithholdingCommand(WithholdingConcept.ISR_FEES, new BigDecimal(base), null, null);
    }

    private Report606 report(YearMonth month) {
        return reports.buildReport(10, month, OWN);
    }

    private static Row row(Report606 report, String ncf) {
        return report.rows().stream().filter(row -> row.ncf().equals(ncf)).findFirst().orElseThrow();
    }

    @Test
    void theFileIsTheOneTheDgiiToolWrites() {
        var person = supplier(10, PERSON);
        cash(person, "B0100000001", "2026-11-05");
        var electronic = credit(person, "E310000000001", "2026-11-10");
        pay(electronic, "1180.00", "2026-11-20", SupplierPaymentMethod.TRANSFER, new WithholdingCommand(
            WithholdingConcept.ISR_FEES, new BigDecimal("1000.00"), WithholdingConcept.ITBIS_INDIVIDUAL,
            new BigDecimal("180.00")));

        var report = report(NOVEMBER);

        assertEquals("DGII_F_606_401007551_202611.TXT", Report606File.fileName(report));
        assertEquals("606|401007551|202611|2\r\n"
            + "00100000001|2|02|B0100000001||20261105|20261105|1000.00|0.00|1000.00|180.00||||180.00||||||||01\r\n"
            + "00100000001|2|02|E310000000001||20261110|20261120|1000.00|0.00|1000.00|180.00|180.00|||180.00||02|150.00|||||02",
            Report606File.toContent(report));
        assertEquals(23, Report606File.toContent(report).split("\r\n")[1].split("\\|", -1).length);
    }

    /** Selective tax, other fees and tip go in their columns; the ITBIS creditable in advance does not carry the part that went to cost. */
    @Test
    void theOtherTaxesOfAnInvoiceAndOfItsNoteAreReported() {
        var purchase = fees(supplier(10, PERSON), "B0100000001", "2026-11-05", PaymentCondition.CREDIT,
            PurchaseStatus.REGISTERED, new PurchaseTaxes(new BigDecimal("50.00"), new BigDecimal("20.00"),
                new BigDecimal("100.00"), new BigDecimal("60.00"), new BigDecimal("30.00")));
        assertEquals(new BigDecimal("1350.00"), purchase.getTotal());
        assertEquals(new BigDecimal("1350.00"), purchase.getBalance());
        // 18.00 of ITBIS: a third to cost and a sixth proportional, as in the invoice.
        note(purchase, SupplierNoteKind.CREDIT, "B0400000001", "2026-11-08", new AddedTaxes(new BigDecimal("5"),
            new BigDecimal("2.00"), new BigDecimal("10.00")), CashPayment.NONE);

        var report = report(NOVEMBER);

        assertEquals("606|401007551|202611|2\r\n"
            + "00100000001|2|02|B0100000001||20261105||1000.00|0.00|1000.00|180.00||30.00|60.00|120.00|||||50.00|20.00|100.00|04\r\n"
            + "00100000001|2|02|B0400000001|B0100000001|20261108||100.00|0.00|100.00|18.00||3.00|6.00|12.00|||||5.00|2.00|10.00|06",
            Report606File.toContent(report));
        assertEquals(new PurchaseTaxes(new BigDecimal("45.00"), new BigDecimal("18.00"), new BigDecimal("90.00"),
            new BigDecimal("54.00"), new BigDecimal("27.00")), report.totals().taxes());
        // What they cost extra reaches the reports: 50 + 20 + 100 + 60, and 5 + 2 + 10 + 6 from the note.
        assertEquals(List.of("230.00", "23.00"), jdbc.queryForList("""
            SELECT (payload::jsonb) -> 'data' ->> 'extraCost' FROM outbox_events
            WHERE topic = 'purchasing.purchases.v1' ORDER BY created_at""", String.class));
    }

    /** Each note alone would take 10.00 to cost instead of 10.004: ten of them would leave 0.04 of the invoice. */
    @Test
    void partialNotesOfSeveralMonthsAddUpToTheItbisTheInvoiceTookToCost() {
        var purchase = fees(supplier(10, PERSON), "B0100000001", "2026-10-05", PaymentCondition.CREDIT,
            PurchaseStatus.REGISTERED, new PurchaseTaxes(null, null, null, new BigDecimal("100.04"), new BigDecimal("33.33")));
        for (int i = 0; i < 10; i++) {
            note(purchase, SupplierNoteKind.CREDIT, "B04%08d".formatted(i + 1), i < 5 ? "2026-10-20" : "2026-11-08",
                CashPayment.NONE);
        }

        var left = report(OCTOBER).totals().taxes().plus(report(NOVEMBER).totals().taxes());
        assertEquals(new BigDecimal("0.00"), left.itbisToCost());
        assertEquals(new BigDecimal("0.00"), left.itbisProportional());
        assertEquals(new BigDecimal("100.04"), jdbc.queryForObject("""
            SELECT sum(((payload::jsonb) -> 'data' ->> 'extraCost')::numeric) FROM outbox_events
            WHERE topic = 'purchasing.purchases.v1' AND event_type LIKE '%note%'""", BigDecimal.class));
    }

    /** The instructions ask to send the document again, with its original date, in the month in which it is withheld. */
    @Test
    void aWithholdingSendsAgainTheInvoiceOfAnotherMonth() {
        var purchase = credit(supplier(10, PERSON), "B0100000001", "2026-10-05");
        pay(purchase, "590.00", "2026-10-20", SupplierPaymentMethod.CASH, WithholdingCommand.NONE);
        pay(purchase, "590.00", "2026-11-20", SupplierPaymentMethod.CHECK, withhold("1000.00"));

        // In October there was only a partial payment without a withholding: the document was not paid.
        var october = row(report(OCTOBER), "B0100000001");
        assertNull(october.paidOn());
        assertEquals("04", october.paymentForm());

        var november = report(NOVEMBER);
        var again = row(november, "B0100000001");
        assertEquals(Kind.WITHHOLDING, again.kind());
        assertEquals(LocalDate.parse("2026-10-05"), again.documentDate());
        assertEquals(LocalDate.parse("2026-11-20"), again.paidOn());
        assertEquals("02", again.paymentForm());
        assertEquals("02", again.isrType());
        // It was already invoiced in October: it only adds what was withheld.
        assertEquals(new BigDecimal("0.00"), november.totals().invoiced());
        assertEquals(new BigDecimal("150.00"), november.totals().isrWithheld());
        assertEquals(1, november.withheld().size());
        assertEquals(WithholdingConcept.ISR_FEES, november.withheld().getFirst().concept());
        assertEquals(new BigDecimal("1000.00"), november.withheld().getFirst().base());
    }

    @Test
    void aLaterPaymentWithoutWithholdingIsNotSentAgain() {
        var purchase = credit(supplier(10, COMPANY), "B0100000001", "2026-10-05");
        pay(purchase, "1180.00", "2026-11-20", SupplierPaymentMethod.CASH, WithholdingCommand.NONE);
        assertEquals(List.of(), report(NOVEMBER).rows());
    }

    @Test
    void severalMethodsAreMixedAndACreditNoteHelpsToSettle() {
        var purchase = credit(supplier(10, COMPANY), "B0100000001", "2026-11-05");
        note(purchase, SupplierNoteKind.CREDIT, "B0400000001", "2026-11-08", CashPayment.NONE);
        pay(purchase, "500.00", "2026-11-10", SupplierPaymentMethod.CASH, WithholdingCommand.NONE);
        pay(purchase, "562.00", "2026-11-12", SupplierPaymentMethod.CARD, WithholdingCommand.NONE);

        var report = report(NOVEMBER);
        assertEquals(LocalDate.parse("2026-11-12"), row(report, "B0100000001").paidOn());
        assertEquals("07", row(report, "B0100000001").paymentForm());
        var note = row(report, "B0400000001");
        assertEquals(Kind.NOTE, note.kind());
        assertEquals("B0100000001", note.modifiedNcf());
        assertEquals("06", note.paymentForm());
        assertEquals(new BigDecimal("900.00"), report.totals().invoiced());
        assertEquals(new BigDecimal("162.00"), report.totals().itbis());
    }

    @Test
    void aNoteGoesInItsOwnMonth() {
        var purchase = cash(supplier(10, COMPANY), "B0100000001", "2026-10-05");
        note(purchase, SupplierNoteKind.DEBIT, "B0300000001", "2026-11-08", PAID);
        assertEquals(1, report(OCTOBER).rows().size());
        var debit = report(NOVEMBER).rows().getFirst();
        assertEquals("B0300000001", debit.ncf());
        assertEquals("01", debit.paymentForm());
        assertEquals(LocalDate.parse("2026-11-08"), debit.paidOn());
    }

    @Test
    void whatTheDgiiWouldRejectStaysOutOfTheFile() {
        var company = supplier(10, COMPANY);
        var withoutTaxId = supplier(10, null);
        cash(company, "B0100000001", "2026-11-01");
        // It can no longer be registered twice, but one from before that rule may remain.
        var repeated = cash(company, "B0100000008", "2026-11-02");
        jdbc.update("UPDATE purchases SET ncf = 'B0100000001' WHERE id = ?", repeated.getId());
        cash(company, "B9900000001", "2026-11-03");
        cash(withoutTaxId, "B0100000002", "2026-11-04");
        // Minor expenses: the company issues it, so it carries its RNC even if the supplier has none.
        cash(withoutTaxId, "B1300000001", "2026-11-05");

        var report = report(NOVEMBER);

        assertEquals(List.of(List.of(), List.of(Problem.DUPLICATED), List.of(Problem.NCF), List.of(Problem.TAX_ID), List.of()),
            report.rows().stream().map(Row::problems).toList());
        assertEquals(OWN, report.rows().getLast().taxId());
        assertEquals("606|401007551|202611|2", Report606File.toContent(report).split("\r\n")[0]);
    }

    @Test
    void whatDoesNotBelongIsListedApart() {
        var company = supplier(10, COMPANY);
        cash(company, null, "2026-11-01");
        cash(company, "E320000000001", "2026-11-02");
        fees(company, "B0100000009", "2026-11-03", PaymentCondition.CASH, PurchaseStatus.DRAFT);

        var report = report(NOVEMBER);

        assertEquals(List.of(), report.rows());
        assertEquals(List.of(Reason.WITHOUT_NCF, Reason.CONSUMER),
            report.excluded().stream().map(Report606.Excluded::reason).toList());
        assertEquals(1, report.drafts());
        assertEquals(List.of(), reports.buildReport(11, NOVEMBER, OWN).excluded());
    }

    private static void assertMoney(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), () -> expected + " ≠ " + actual);
    }

    private static WithholdingCommand withholdItbis(WithholdingConcept concept, String base) {
        return new WithholdingCommand(null, null, concept, new BigDecimal(base));
    }

    @Test
    void theIt1SplitsTheItbisLikeThe606() {
        var company = supplier(10, COMPANY);
        // 180.00 of ITBIS: 30 to cost, 50 proportional and 100 deductible.
        fees(company, "B0100000001", "2026-11-05", PaymentCondition.CASH, PurchaseStatus.REGISTERED,
            new PurchaseTaxes(null, null, null, new BigDecimal("30.00"), new BigDecimal("50.00")));
        var other = cash(company, "B0100000002", "2026-11-06");
        // 18.00 of ITBIS that are subtracted.
        note(other, SupplierNoteKind.CREDIT, "B0400000001", "2026-11-20", PAID);
        cash(company, null, "2026-11-07");
        cash(company, "B0200000001", "2026-11-08");
        cash(company, "B0100000009", "2026-10-08");
        cash(supplier(10, null), "B0100000003", "2026-11-09");

        var it1 = reports.buildPurchasesIt1(10, NOVEMBER, OWN);

        assertMoney("30", it1.toCost().services());
        assertMoney("50", it1.proportional().services());
        assertMoney("262", it1.deductible().services());
        assertMoney("0", it1.deductible().goods());
        assertMoney("180", it1.leftOut());
    }

    @Test
    void theIt1ClassifiesWhatWasWithheldByTheMonthOfThePayment() {
        pay(credit(supplier(10, PERSON), "B0100000001", "2026-10-05"), "1180.00", "2026-11-10",
            SupplierPaymentMethod.CASH, withholdItbis(WithholdingConcept.ITBIS_INDIVIDUAL, "180.00"));
        var company = supplier(10, COMPANY);
        pay(credit(company, "B0100000002", "2026-11-05"), "1180.00", "2026-11-11", SupplierPaymentMethod.CASH,
            withholdItbis(WithholdingConcept.ITBIS_PROFESSIONAL, "180.00"));
        pay(credit(company, "B0100000003", "2026-11-06"), "1180.00", "2026-11-12", SupplierPaymentMethod.CASH,
            withholdItbis(WithholdingConcept.ITBIS_SECURITY, "180.00"));
        pay(credit(company, "B0100000004", "2026-11-07"), "1180.00", "2026-11-13", SupplierPaymentMethod.CASH,
            withholdItbis(WithholdingConcept.ITBIS_INDIVIDUAL, "180.00"));

        var withheld = reports.buildPurchasesIt1(10, NOVEMBER, OWN).withheld();

        assertMoney("180", withheld.individuals());
        assertMoney("54", withheld.companiesPartial());
        assertMoney("180", withheld.companiesFull());
        assertMoney("180", withheld.simplified18());
        assertMoney("0", withheld.simplified16());
        assertMoney("0", withheld.informal18());
        assertMoney("0", reports.buildPurchasesIt1(10, OCTOBER, OWN).withheld().individuals());
    }
}
