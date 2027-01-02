package com.sanigest.purchasing.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.purchasing.dtos.command.ExpenseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseLineCommand;
import com.sanigest.purchasing.dtos.view.PurchaseReceptions;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.embeddable.AddedTaxes;
import com.sanigest.purchasing.entity.embeddable.PurchaseTaxes;
import com.sanigest.purchasing.entity.embeddable.Withholding;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;
import com.sanigest.purchasing.enums.category.ExpenseCategory;
import com.sanigest.purchasing.enums.category.WithholdingConcept;
import com.sanigest.purchasing.enums.status.PaymentStatus;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.status.ReceptionStatus;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.enums.type.ReceiptType;
import com.sanigest.purchasing.enums.type.SupplierNoteKind;
import com.sanigest.purchasing.support.PurchaseCommands;
import com.sanigest.purchasing.utils.calculator.PurchaseCalculator;
import com.sanigest.purchasing.utils.calculator.PurchaseCosts;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What every purchase, supplier note and payment fulfills, whatever the amounts. */
class MoneyPropertiesTest {

    private static final BigDecimal ZERO = PurchaseCalculator.ZERO;

    record Line(BigDecimal quantity, BigDecimal unitCost, BigDecimal discountPercent, BigDecimal itbisRate) {

        PurchaseCalculator.Amounts amounts() {
            return PurchaseCalculator.calculateLine(quantity, unitCost, discountPercent, itbisRate);
        }
    }

    /** An invoice's ITBIS and the parts of it that are not fully creditable. */
    record Itbis(BigDecimal invoiced, BigDecimal toCost, BigDecimal proportional) {}

    record Note(SupplierNoteKind kind, int percent) {}

    enum Action { PAYMENT, CREDIT_NOTE, DEBIT_NOTE }

    /** Something that happens to a purchase, for {@code percent} of what is left. */
    record Step(Action action, int percent, int withheldRate) {}

    @Property
    void theLinesAddUpToTheTotal(@ForAll("lines") List<Line> lines) {
        var amounts = lines.stream().map(Line::amounts).toList();
        var sum = PurchaseCalculator.sum(amounts);

        for (var lineAmounts : amounts) {
            for (var amount : List.of(lineAmounts.subtotal(), lineAmounts.discount(), lineAmounts.itbis(),
                lineAmounts.total())) {
                assertEquals(2, amount.scale());
                assertNotNegative(amount);
            }
            assertAtMost(lineAmounts.subtotal(), lineAmounts.discount());
        }
        assertEquals(sum.total(), sum.subtotal().subtract(sum.discount()).add(sum.itbis()));
        assertEquals(sum.total(), amounts.stream().map(PurchaseCalculator.Amounts::total).reduce(ZERO, BigDecimal::add));
    }

    /** Credit and debit notes until nothing is left: what they took to cost is what the invoice had. */
    @Property
    void theItbisOfTheNotesAddsUpToTheInvoice(@ForAll("itbis") Itbis itbis, @ForAll("notes") List<Note> notes) {
        var taxes = new PurchaseTaxes(null, null, null, itbis.toCost(), itbis.proportional());
        var left = itbis.invoiced();
        var credited = PurchaseTaxes.NONE;
        for (int i = 0; i <= notes.size(); i++) {
            var note = i < notes.size() ? notes.get(i) : new Note(SupplierNoteKind.CREDIT, 100);
            var amount = part(note.kind() == SupplierNoteKind.CREDIT ? left : itbis.invoiced(), note.percent());
            var split = taxes.ofNote(note.kind(), AddedTaxes.NONE, left, amount, itbis.invoiced());

            assertNotNegative(split.itbisToCost());
            assertNotNegative(split.itbisProportional());
            assertAtMost(amount, split.itbisToCost().add(split.itbisProportional()));
            boolean credit = note.kind() == SupplierNoteKind.CREDIT;
            left = credit ? left.subtract(amount) : left.add(amount);
            credited = credited.plus(credit ? split : split.negate());
        }
        assertEquals(taxes.itbisToCost(), credited.itbisToCost());
        assertEquals(taxes.itbisProportional(), credited.itbisProportional());
    }

    /** The goods cost what the invoice charges and is not recovered, whatever the number of products and deliveries. */
    @Property
    void theCostOfWhatIsReceivedAddsUpToTheInvoice(@ForAll("lines") List<Line> lines, @ForAll("money") BigDecimal tip,
            @ForAll("deliveries") List<Integer> deliveries) {
        var purchase = goods(lines, tip);
        var costs = PurchaseCosts.byProduct(purchase);
        assertEquals(purchase.getNetAmount().add(tip), costs.values().stream().reduce(ZERO, BigDecimal::add));
        for (var product : PurchaseReceptions.of(purchase, List.of()).products()) {
            var cost = costs.get(product.productId());
            BigDecimal before = BigDecimal.ZERO, received = ZERO;
            for (int i = 0; i <= deliveries.size(); i++) {
                var left = product.ordered().subtract(before);
                var quantity = i == deliveries.size() ? left
                    : left.multiply(BigDecimal.valueOf(deliveries.get(i))).movePointLeft(2).setScale(4, RoundingMode.DOWN);
                var part = PurchaseCosts.receivedCost(cost, product.ordered(), before, quantity);
                assertNotNegative(part);
                before = before.add(quantity);
                received = received.add(part);
            }
            assertEquals(cost, received);
        }
    }

    @Property
    void theBalanceIsNeverNegativeNorIsMoreReturnedThanPaid(@ForAll("money") BigDecimal amount,
            @ForAll PaymentCondition condition, @ForAll("steps") List<Step> steps) {
        var purchase = expense(amount.add(BigDecimal.ONE), condition);
        BigDecimal paid = condition == PaymentCondition.CASH ? purchase.getTotal() : ZERO;
        BigDecimal returned = ZERO;
        for (var step : steps) {
            boolean payment = step.action() == Action.PAYMENT;
            var base = payment ? purchase.getBalance()
                : step.action() == Action.CREDIT_NOTE ? purchase.getNetTotal() : purchase.getTotal();
            var value = part(base, step.percent());
            if (value.signum() == 0) continue;
            if (payment) {
                var withholding = new Withholding();
                withholding.withholdIsr(WithholdingConcept.values()[0], BigDecimal.valueOf(step.withheldRate()), value);
                purchase.applyPayment(value, withholding);
                paid = paid.add(value).subtract(withholding.getTotal());
            } else if (step.action() == Action.CREDIT_NOTE) {
                returned = returned.add(purchase.applyNote(SupplierNoteKind.CREDIT, value));
            } else {
                paid = paid.add(purchase.applyNote(SupplierNoteKind.DEBIT, value));
            }
            assertNotNegative(purchase.getBalance());
            assertAtMost(purchase.getNetTotal(), purchase.getBalance());
            assertAtMost(paid, returned);
            assertEquals(purchase.getBalance().signum() == 0, purchase.getPaymentStatus() == PaymentStatus.PAID);
        }
    }

    @Provide
    Arbitrary<BigDecimal> money() {
        return Arbitraries.oneOf(decimal("0", "5", 2), decimal("0", "99999999", 2));
    }

    @Provide
    Arbitrary<List<Line>> lines() {
        var quantity = Arbitraries.oneOf(decimal("0.0001", "2", 4), decimal("0.0001", "9999", 4));
        return Combinators.combine(quantity, money(), decimal("0", "100", 2), decimal("0", "18", 2)).as(Line::new)
            .list().ofMinSize(1).ofMaxSize(6);
    }

    @Provide
    Arbitrary<List<Integer>> deliveries() {
        return Arbitraries.integers().between(0, 100).list().ofMaxSize(5);
    }

    @Provide
    Arbitrary<Itbis> itbis() {
        var percent = Arbitraries.integers().between(0, 100);
        return Combinators.combine(money(), percent, percent).as((invoiced, toCost, proportional) -> {
            var cost = part(invoiced, toCost);
            return new Itbis(invoiced, cost, part(invoiced.subtract(cost), proportional));
        }).filter(itbis -> itbis.invoiced().signum() > 0);
    }

    @Provide
    Arbitrary<List<Note>> notes() {
        return Combinators.combine(Arbitraries.of(SupplierNoteKind.class), Arbitraries.integers().between(1, 100))
            .as(Note::new).list().ofMaxSize(6);
    }

    @Provide
    Arbitrary<List<Step>> steps() {
        return Combinators.combine(Arbitraries.of(Action.class), Arbitraries.integers().between(1, 100),
            Arbitraries.integers().between(0, 27)).as(Step::new).list().ofMinSize(1).ofMaxSize(10);
    }

    private static Arbitrary<BigDecimal> decimal(String min, String max, int scale) {
        return Arbitraries.bigDecimals().between(new BigDecimal(min), new BigDecimal(max)).ofScale(scale);
    }

    private static Purchase expense(BigDecimal amount, PaymentCondition condition) {
        boolean cash = condition == PaymentCondition.CASH;
        var command = new PurchaseCommand(10, PurchaseType.EXPENSE, UUID.randomUUID(), PurchaseCommands.DATE, null,
            ReceiptType.CREDITO_FISCAL, "B0100000001", condition, cash ? null : PurchaseCommands.DATE.plusDays(30), null,
            PurchaseStatus.REGISTERED, List.of(), null, null, null,
            new ExpenseCommand(ExpenseCategory.ELECTRICITY, "Electricidad", amount, new BigDecimal("18")),
            cash ? PurchaseCommands.PAID : null, null, null);
        return Purchase.create(command, "GAS-000001", "Edesur", Map.of(), UUID.randomUUID(), UUID.randomUUID());
    }

    /** The first two lines repeat the product. */
    private static Purchase goods(List<Line> lines, BigDecimal tip) {
        var products = Stream.generate(UUID::randomUUID).limit(lines.size()).toList();
        var commands = IntStream.range(0, lines.size())
            .mapToObj(index -> new PurchaseLineCommand(products.get(Math.max(0, index - 1)),
            null, lines.get(index).quantity(), lines.get(index).unitCost(), lines.get(index).discountPercent(),
            lines.get(index).itbisRate())).toList();
        var command = new PurchaseCommand(10, PurchaseType.PURCHASE, UUID.randomUUID(), PurchaseCommands.DATE, null,
            ReceiptType.CREDITO_FISCAL, "B0100000001", PaymentCondition.CASH, null, null, PurchaseStatus.REGISTERED, commands,
            ReceptionStatus.PENDING, null, null, null, PurchaseCommands.PAID, null,
            null, null, new PurchaseTaxes(null, null, tip, null, null), null);
        return Purchase.create(command, "CMP-000001", "Papelera", products.stream().distinct()
            .collect(Collectors.toMap(productId -> productId, productId -> new CatalogProduct("Producto", true, true))), UUID.randomUUID(),
            UUID.randomUUID());
    }

    private static BigDecimal part(BigDecimal amount, int percent) {
        return PurchaseCalculator.roundToCents(amount.multiply(BigDecimal.valueOf(percent)).movePointLeft(2));
    }

    private static void assertNotNegative(BigDecimal amount) {
        assertTrue(amount.signum() >= 0, () -> amount + " is negative");
    }

    private static void assertAtMost(BigDecimal limit, BigDecimal amount) {
        assertTrue(amount.compareTo(limit) <= 0, () -> amount + " is over " + limit);
    }
}
