package com.sanigest.billing.policy;

import static com.sanigest.billing.support.Invoices.ISSUE_DATE;
import static com.sanigest.billing.support.Invoices.ITEMS;
import static com.sanigest.billing.support.Invoices.PRODUCT;
import static com.sanigest.billing.support.Invoices.SERVICE;
import static com.sanigest.billing.support.Invoices.WITH_TAX_ID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.billing.dtos.command.CashPayment;
import com.sanigest.billing.dtos.command.CreateCreditNoteCommand;
import com.sanigest.billing.dtos.command.InvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.dtos.command.RegisterCollectionCommand.Tender;
import com.sanigest.billing.dtos.command.RegisterPaymentCommand;
import com.sanigest.billing.dtos.integration.InvoiceIssuer;
import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Payment;
import com.sanigest.billing.entity.embeddable.CreditNoteLine;
import com.sanigest.billing.entity.embeddable.InvoiceLine;
import com.sanigest.billing.entity.embeddable.SaleTaxes;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.status.PaymentStatus;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What every invoice, credit note and payment fulfills, whatever the amounts. */
class MoneyPropertiesTest {

    private static final BigDecimal ZERO = InvoiceCalculator.ZERO;
    private static final BigDecimal CENT = new BigDecimal("0.01");
    private static final InvoiceIssuer ISSUER = new InvoiceIssuer("Ferretería Central", "131000009", false);

    /** An invoice issued on credit. Unlike {@link Invoice}, a failure prints its amounts. */
    record Sale(List<InvoiceLineCommand> lines, BigDecimal selectiveTax, BigDecimal otherTaxes, BigDecimal legalTip) {

        Invoice invoice() {
            var command = new InvoiceCommand(10, WITH_TAX_ID.id(), InvoiceReceiptType.CREDITO_FISCAL,
                PaymentCondition.CREDIT, ISSUE_DATE, ISSUE_DATE.plusDays(30), null, InvoiceStatus.ISSUED, lines, null, null,
                new SaleTaxes(selectiveTax, otherTaxes, legalTip), null);
            return Invoice.create(UUID.randomUUID(), command, "FAC-000001", "B0100000001", WITH_TAX_ID, ITEMS,
                UUID.randomUUID(), UUID.randomUUID());
        }
    }

    /** Something that happens to an invoice: a payment or a credit note for {@code percent} of what is left. */
    record Step(boolean payment, int percent, int withheldPercent) {}

    @Property
    void aLineAddsUp(@ForAll("lines") InvoiceLineCommand line) {
        var amounts = InvoiceCalculator.calculateLine(line.quantity(), line.unitPrice(), line.discountPercent(),
            line.itbisRate());

        for (var amount : List.of(amounts.subtotal(), amounts.discount(), amounts.itbis(), amounts.total())) {
            assertEquals(2, amount.scale());
            assertNotNegative(amount);
        }
        assertAtMost(amounts.subtotal(), amounts.discount());
        assertEquals(amounts.total(), amounts.subtotal().subtract(amounts.discount()).add(amounts.itbis()));
        // Three roundings of half a cent each: the error never grows with the amount.
        var exact = line.quantity().multiply(line.unitPrice())
            .multiply(BigDecimal.ONE.subtract(line.discountPercent().movePointLeft(2)))
            .multiply(BigDecimal.ONE.add(line.itbisRate().movePointLeft(2)));
        assertAtMost(new BigDecimal("0.02"), amounts.total().subtract(exact).abs());
    }

    @Property
    void theLinesAddUpToTheTotalInAnyOrder(@ForAll("sales") Sale sale) {
        var invoice = sale.invoice();
        assertEquals(invoice.getTotal(),
            sum(invoice.getLines(), InvoiceLine::getTotal).add(invoice.getTaxes().added()));
        assertEquals(invoice.getTotal(), invoice.getNet().add(invoice.getItbis()).add(invoice.getTaxes().added()));
        assertEquals(invoice.getTotal(), invoice.getBalance());

        var amounts = new ArrayList<>(invoice.getLines().stream()
            .map(invoiceLine -> InvoiceCalculator.calculateLine(invoiceLine.getQuantity(),
            invoiceLine.getUnitPrice(), invoiceLine.getDiscountPercent(), invoiceLine.getItbisRate())).toList());
        var sum = InvoiceCalculator.sum(amounts);
        Collections.reverse(amounts);
        assertEquals(sum, InvoiceCalculator.sum(amounts));
    }

    /** Within 30 days they return the ITBIS; later, everything but the ITBIS. */
    @Property
    void partialCreditNotesAddUpToTheInvoice(@ForAll("sales") Sale sale,
            @ForAll("percents") List<Integer> percents, @ForAll boolean late) {
        var invoice = sale.invoice();
        var notes = new ArrayList<CreditNote>();
        for (int percent : percents) credit(invoice, notes, percent, late);
        credit(invoice, notes, 100, late);

        // Not the subtotal and the discount apart: what has a 100% discount leaves nothing to credit.
        assertEquals(invoice.getNet(), sum(notes, CreditNote::getNet));
        assertEquals(late ? ZERO : invoice.getItbis(), sum(notes, CreditNote::getItbis));
        assertEquals(invoice.getTaxes(), notes.stream().map(CreditNote::getTaxes).reduce(SaleTaxes.NONE, SaleTaxes::plus));
        assertEquals(late ? invoice.getItbis() : ZERO, invoice.getNetTotal());
        assertEquals(invoice.getNetTotal(), invoice.getBalance());
        for (var note : notes) {
            for (var amount : List.of(note.getNet(), note.getItbis(), note.getTaxes().selectiveTax(),
                    note.getTaxes().otherTaxes(), note.getTaxes().legalTip())) {
                assertNotNegative(amount);
            }
        }
    }

    @Property
    void theBalanceIsNeverNegativeNorIsMoreRefundedThanReceived(@ForAll("sales") Sale sale,
            @ForAll("steps") List<Step> steps) {
        var invoice = sale.invoice();
        var notes = new ArrayList<CreditNote>();
        BigDecimal received = ZERO;
        BigDecimal refunded = ZERO;
        for (var step : steps) {
            if (step.payment()) {
                var amount = part(invoice.getBalance(), step.percent());
                if (amount.signum() == 0) continue;
                var payment = payment(invoice, amount, part(amount, step.withheldPercent()));
                invoice.applyPayment(payment);
                received = received.add(payment.getReceived());
            } else {
                refunded = refunded.add(credit(invoice, notes, step.percent(), false));
            }
            assertNotNegative(invoice.getBalance());
            assertAtMost(invoice.getNetTotal(), invoice.getBalance());
            assertNotNegative(invoice.getCollected());
            assertAtMost(received, refunded);
            assertEquals(invoice.getBalance().signum() == 0, invoice.getPaymentStatus() == PaymentStatus.PAID);
        }
    }

    @Property
    void aPaymentOverTheBalanceIsRejected(@ForAll("sales") Sale sale, @ForAll("money") BigDecimal excess) {
        var invoice = sale.invoice();
        var balance = invoice.getBalance();

        assertThrows(IllegalArgumentException.class, () -> invoice.applyPayment(balance.add(excess).add(CENT)));
        assertEquals(balance, invoice.getBalance());
    }

    @Property
    void aCashCollectionIsSplitWithoutLosingACent(@ForAll("money") BigDecimal balance,
            @ForAll("tenders") List<Tender> tenders) {
        var split = CashPolicy.split(balance, tenders);

        assertEquals(split.received(), split.applied().add(split.change()));
        assertEquals(split.received(), split.cash().add(split.others()));
        assertAtMost(balance, split.applied());
        // Otherwise the change does not fit in the cash and the collection is rejected.
        if (!split.excessOverCash()) assertEquals(split.applied(), sum(split.appliedByTender(), amount -> amount));
        split.appliedByTender().forEach(MoneyPropertiesTest::assertNotNegative);
    }

    @Provide
    Arbitrary<BigDecimal> money() {
        return Arbitraries.oneOf(decimal("0", "5", 2), decimal("0", "99999999", 2));
    }

    @Provide
    Arbitrary<InvoiceLineCommand> lines() {
        var quantity = Arbitraries.oneOf(decimal("0.0001", "2", 4), decimal("0.0001", "9999", 4),
            Arbitraries.integers().between(1, 50).map(BigDecimal::valueOf));
        var discount = Arbitraries.oneOf(Arbitraries.just(ZERO), decimal("0", "100", 2));
        return Combinators.combine(Arbitraries.of(PRODUCT, SERVICE), quantity, money(), discount,
            Arbitraries.of(TaxRules.ITBIS_RATES)).as((product, lineQuantity, price, discountPercent, rate) ->
                new InvoiceLineCommand(product, lineQuantity, price, discountPercent, rate, false));
    }

    @Provide
    Arbitrary<Sale> sales() {
        var tax = Arbitraries.oneOf(Arbitraries.just(ZERO), money());
        return Combinators.combine(lines().list().ofMinSize(1).ofMaxSize(6), tax, tax, tax).as(Sale::new)
            // InvoicePolicy rejects taxes without an amount.
            .filter(sale -> sale.invoice().getNet().signum() > 0);
    }

    @Provide
    Arbitrary<List<Integer>> percents() {
        return Arbitraries.integers().between(1, 100).list().ofMaxSize(6);
    }

    @Provide
    Arbitrary<List<Step>> steps() {
        var percent = Arbitraries.integers().between(1, 100);
        return Combinators.combine(Arbitraries.of(true, false), percent, Arbitraries.integers().between(0, 100))
            .as(Step::new).list().ofMinSize(1).ofMaxSize(10);
    }

    @Provide
    Arbitrary<List<Tender>> tenders() {
        return Combinators.combine(Arbitraries.of(PaymentMethod.class), money().map(CENT::add))
            .as((method, amount) -> new Tender(method, UUID.randomUUID(), amount, null))
            .list().ofMinSize(1).ofMaxSize(CashPolicy.MAX_TENDERS);
    }

    private static Arbitrary<BigDecimal> decimal(String min, String max, int scale) {
        return Arbitraries.bigDecimals().between(new BigDecimal(min), new BigDecimal(max)).ofScale(scale);
    }

    /**
     * Credits {@code percent} of what is left of each line, like {@code CreditNoteService}: a note without an amount is
     * rejected and credits nothing.
     *
     * @return what is refunded
     */
    private static BigDecimal credit(Invoice invoice, List<CreditNote> notes, int percent, boolean late) {
        var lines = IntStream.range(0, invoice.getLines().size()).mapToObj(index -> {
            var line = invoice.getLines().get(index);
            var before = notes.stream().flatMap(creditNote -> creditNote.getLines().stream())
                .filter(creditNoteLine -> creditNoteLine.getInvoiceLine() == index)
                .map(creditNoteLine -> creditNoteLine.getCredited().getQuantity())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
            var left = line.getQuantity().subtract(before);
            var quantity = left.multiply(BigDecimal.valueOf(percent)).movePointLeft(2).setScale(4, RoundingMode.UP).min(left);
            return new CreditNoteLine(index, line, before, quantity, List.of(), late);
        }).filter(creditNoteLine -> creditNoteLine.getCredited().getQuantity().signum() > 0).toList();
        if (lines.isEmpty()) return ZERO;
        var command = new CreateCreditNoteCommand(10, invoice.getId(), 0, "Devolución", false, List.of(), CashPayment.NONE,
            UUID.randomUUID());
        var note = CreditNote.create(command, invoice, lines, ISSUER, ISSUE_DATE, late, sum(notes, CreditNote::getNet),
            UUID.randomUUID(), "Ana");
        if (note.getTotal().signum() == 0) return ZERO;
        notes.add(note);
        return invoice.applyCredit(note.getTotal());
    }

    private static Payment payment(Invoice invoice, BigDecimal amount, BigDecimal withheld) {
        return Payment.create(invoice, "REC-000001", new RegisterPaymentCommand(10, invoice.getId(), amount, ISSUE_DATE,
            PaymentMethod.CASH, UUID.randomUUID(), null, null, 0, UUID.randomUUID(), withheld, null), UUID.randomUUID(),
            "Ana");
    }

    private static BigDecimal part(BigDecimal amount, int percent) {
        return InvoiceCalculator.roundToCents(amount.multiply(BigDecimal.valueOf(percent)).movePointLeft(2));
    }

    private static <T> BigDecimal sum(List<T> items, Function<T, BigDecimal> amount) {
        return items.stream().map(amount).reduce(ZERO, BigDecimal::add);
    }

    private static void assertNotNegative(BigDecimal amount) {
        assertTrue(amount.signum() >= 0, () -> amount + " is negative");
    }

    private static void assertAtMost(BigDecimal limit, BigDecimal amount) {
        assertTrue(amount.compareTo(limit) <= 0, () -> amount + " is over " + limit);
    }
}
