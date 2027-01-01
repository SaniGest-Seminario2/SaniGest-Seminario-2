package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.report.Report606;
import com.sanigest.purchasing.dtos.report.Report606.Excluded;
import com.sanigest.purchasing.dtos.report.Report606.Kind;
import com.sanigest.purchasing.dtos.report.Report606.Problem;
import com.sanigest.purchasing.dtos.report.Report606.Reason;
import com.sanigest.purchasing.dtos.report.Report606.Row;
import com.sanigest.purchasing.dtos.report.Report606.Totals;
import com.sanigest.purchasing.dtos.report.Report606.Withheld;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.entity.SupplierPayment;
import com.sanigest.purchasing.entity.embeddable.PurchaseTaxes;
import com.sanigest.purchasing.entity.embeddable.Withholding;
import com.sanigest.purchasing.enums.category.WithholdingConcept;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.SupplierNoteKind;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;
import com.sanigest.purchasing.utils.calculator.PurchaseCalculator;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What a month's 606 carries and what would be rejected, according to the DGII's instructions (February 2026) and the
 * validations of its Excel tool. It includes the received e-CFs: the instructions ask for it. See docs/tax-report-606.md.
 */
public final class Report606Policy {

    /** Series the DGII's tool accepts. */
    private static final Pattern NCF = Pattern.compile("B(0[1-4]|1[1-5]|17)\\d{8}|E(3[1-4]|4[1-5]|47)\\d{10}");
    private static final Pattern TAX_ID = Pattern.compile("\\d{9}|\\d{11}");
    private static final Set<String> CONSUMER = Set.of("B02", "E32");
    /** The company itself issues them: they carry its RNC, not the supplier's. */
    private static final Set<String> PETTY_CASH = Set.of("B13", "E43");

    static final String CASH = "01";
    static final String BANK = "02";
    static final String CARD = "03";
    static final String ON_CREDIT = "04";
    static final String CREDIT_NOTE = "06";
    static final String MIXED = "07";

    private Report606Policy() {}

    /**
     * The registered data that affects the month.
     *
     * @param purchases registered ones dated in the month, and those of other months with some payment
     * or note in this one
     * @param payments  dated in the month
     * @param notes     dated in the month
     * @param noteHistory by purchase, every note of those with some in the month, in the order they were recorded
     */
    public record Source(Collection<Purchase> purchases, List<SupplierPayment> payments, List<SupplierNote> notes,
        Map<UUID, List<SupplierNote>> noteHistory, Map<UUID, Supplier> suppliers, int drafts) {}

    public static Report606 build(YearMonth month, String companyTaxId, Source source) {
        String own = isTaxId(companyTaxId) ? companyTaxId : null;
        var payments = source.payments().stream().collect(Collectors.groupingBy(SupplierPayment::getPurchaseId));
        var notes = source.notes().stream().collect(Collectors.groupingBy(SupplierNote::getPurchaseId));
        var rows = new ArrayList<Row>();
        var excluded = new ArrayList<Excluded>();
        for (var purchase : source.purchases()) {
            var paid = payments.getOrDefault(purchase.getId(), List.of());
            var noted = notes.getOrDefault(purchase.getId(), List.of());
            boolean ofMonth = YearMonth.from(purchase.getDocumentDate()).equals(month);
            var reason = exclusionReason(purchase);
            boolean withheldNow = paid.stream().anyMatch(supplierPayment -> withheld(supplierPayment.getWithholding()));
            if (reason != null) {
                if (reason == Reason.OPENING_BALANCE ? withheldNow : ofMonth) {
                    excluded.add(new Excluded(purchase.getId(), purchase.getNumber(), purchase.getSupplierName(),
                        purchase.getDocumentDate(), purchase.getTotal(), reason));
                }
                continue;
            }
            String taxId = taxId(purchase, source.suppliers(), own);
            if (ofMonth) rows.add(purchaseRow(Kind.PURCHASE, purchase, taxId, paid, noted));
            else if (withheldNow) {
                rows.add(purchaseRow(Kind.WITHHOLDING, purchase, taxId, paid, noted));
            }
            for (var note : noted) {
                rows.add(noteRow(note, purchase, taxId, source.noteHistory().get(purchase.getId())));
            }
        }
        rows.sort(Comparator.comparing(Row::documentDate).thenComparing(Row::number));
        excluded.sort(Comparator.comparing(Excluded::documentDate).thenComparing(Excluded::number));
        var checked = withProblems(rows);
        return new Report606(month, own, checked, calculateTotals(checked), excluded, source.drafts(),
            withheld(month, source));
    }

    /** {@code null} if it goes in the 606. The NCF rules: it is what the DGII sees. */
    private static Reason exclusionReason(Purchase purchase) {
        if (purchase.isOpeningBalance()) return Reason.OPENING_BALANCE;
        if (purchase.getNcf() == null) return Reason.WITHOUT_NCF;
        return CONSUMER.contains(seriesOf(purchase)) ? Reason.CONSUMER : null;
    }

    private static String seriesOf(Purchase purchase) {
        return purchase.getNcf().substring(0, 3);
    }

    private static String taxId(Purchase purchase, Map<UUID, Supplier> suppliers, String own) {
        if (PETTY_CASH.contains(seriesOf(purchase))) return own;
        var supplier = suppliers.get(purchase.getSupplierId());
        return supplier == null || !isTaxId(supplier.getTaxId()) ? null : supplier.getTaxId();
    }

    private static boolean isTaxId(String value) {
        return value != null && TAX_ID.matcher(value).matches();
    }

    private static Row purchaseRow(Kind kind, Purchase purchase, String taxId, List<SupplierPayment> payments,
            List<SupplierNote> notes) {
        boolean cash = purchase.getPaymentCondition() == PaymentCondition.CASH;
        var withholdings = cash ? Stream.ofNullable(purchase.getCashWithholding()).toList()
            : payments.stream().map(SupplierPayment::getWithholding).filter(withholding -> withholding != null)
            .toList();
        // What was withheld requires the payment date. A partial payment without a withholding does not carry it: the document is
        // not paid yet.
        boolean paid = cash || !payments.isEmpty()
            && (withholdings.stream().anyMatch(Report606Policy::withheld) || isSettled(purchase, payments, notes));
        LocalDate paidOn = !paid ? null : cash ? purchase.getDocumentDate()
            : payments.stream().map(SupplierPayment::getPaymentDate).max(Comparator.naturalOrder()).orElseThrow();
        var methods = !paid ? List.<SupplierPaymentMethod>of() : cash ? Stream.ofNullable(purchase.getPaymentMethod())
            .toList()
            : payments.stream().map(SupplierPayment::getMethod).toList();
        BigDecimal isr = sum(withholdings, Withholding::getIsrAmount);
        return new Row(kind, purchase.getId(), purchase.getNumber(), purchase.getSupplierId(),
            purchase.getSupplierName(), taxId,
            purchase.getCostType().code(), purchase.getNcf(), null, purchase.getDocumentDate(), paidOn,
            purchase.getServicesAmount(),
            purchase.getGoodsAmount(), purchase.getItbis(), purchase.getTaxes(),
            sum(withholdings, Withholding::getItbisAmount),
            withholdings.stream().map(Withholding::getIsrConcept)
            .filter(withholdingConcept -> withholdingConcept != null).findFirst()
                .filter(withholdingConcept -> isr.signum() > 0).map(WithholdingConcept::code).orElse(null),
            isr, paid ? paymentForm(methods) : ON_CREDIT, List.of());
    }

    /** Paid in full by the end of the month. It is only asked for the month's ones: all their earlier payments and notes are in it. */
    private static boolean isSettled(Purchase purchase, List<SupplierPayment> payments, List<SupplierNote> notes) {
        BigDecimal due = notes.stream()
            .map(supplierNote -> supplierNote.getKind() == SupplierNoteKind.DEBIT ? supplierNote.getTotal()
                : supplierNote.getTotal().negate())
            .reduce(purchase.getTotal(), BigDecimal::add);
        return due.compareTo(sum(payments, SupplierPayment::getAmount)) <= 0;
    }

    private static Row noteRow(SupplierNote supplierNote, Purchase purchase, String taxId, List<SupplierNote> history) {
        var previous = history.stream().takeWhile(other -> !other.getId().equals(supplierNote.getId())).toList();
        boolean credit = supplierNote.getKind() == SupplierNoteKind.CREDIT;
        boolean paid = !credit && supplierNote.getPaymentMethod() != null;
        return new Row(Kind.NOTE, purchase.getId(), supplierNote.getNumber(), purchase.getSupplierId(),
            purchase.getSupplierName(), taxId,
            purchase.getCostType().code(), supplierNote.getNcf(), purchase.getNcf(), supplierNote.getNoteDate(),
            paid ? supplierNote.getNoteDate() : null,
            supplierNote.getServicesAmount(), supplierNote.getGoodsAmount(), supplierNote.getItbis(),
            purchase.getTaxes().ofNote(supplierNote.getKind(), supplierNote.getTaxes(),
                SupplierNotePolicy.itbisLeft(purchase, previous), supplierNote.getItbis(), purchase.getItbis()),
            PurchaseCalculator.ZERO, null, PurchaseCalculator.ZERO,
            credit ? CREDIT_NOTE : paid ? paymentForm(List.of(supplierNote.getPaymentMethod())) : ON_CREDIT, List.of());
    }

    /** Only the records from before it was requested lack a method: the DGII requires one and cash is declared. */
    private static String paymentForm(List<SupplierPaymentMethod> methods) {
        var forms = methods.stream().map(supplierPaymentMethod -> switch (supplierPaymentMethod) {
            case CASH -> CASH;
            case TRANSFER, CHECK -> BANK;
            case CARD -> CARD;
        }).distinct().toList();
        return forms.isEmpty() ? CASH : forms.size() == 1 ? forms.getFirst() : MIXED;
    }

    /** Of two rows with the same NCF from the same supplier, the second is the duplicate. */
    private static List<Row> withProblems(List<Row> rows) {
        var seen = new HashSet<String>();
        return rows.stream().map(row -> {
            var problems = new ArrayList<Problem>();
            if (row.taxId() == null) problems.add(Problem.TAX_ID);
            if (!NCF.matcher(row.ncf()).matches()) problems.add(Problem.NCF);
            if (row.invoiced().signum() <= 0) problems.add(Problem.AMOUNT);
            if (!seen.add((row.taxId() == null ? row.supplierId() : row.taxId()) + "|"
                + row.ncf())) problems.add(Problem.DUPLICATED);
            return new Row(row.kind(), row.purchaseId(), row.number(), row.supplierId(), row.supplierName(),
                row.taxId(), row.costType(),
                row.ncf(), row.modifiedNcf(), row.documentDate(), row.paidOn(), row.services(), row.goods(),
                row.itbis(), row.taxes(),
                row.itbisWithheld(), row.isrType(), row.isrWithheld(), row.paymentForm(), List.copyOf(problems));
        }).toList();
    }

    private static Totals calculateTotals(List<Row> rows) {
        var ofMonth = rows.stream().filter(row -> row.kind() != Kind.WITHHOLDING).toList();
        return new Totals(sum(ofMonth, row -> signedAmount(row, row.invoiced())),
            sum(ofMonth, row -> signedAmount(row, row.itbis())),
            sum(rows, Row::itbisWithheld), sum(rows, Row::isrWithheld),
            ofMonth.stream().map(row -> CREDIT_NOTE.equals(row.paymentForm()) ? row.taxes().negate() : row.taxes())
                .reduce(PurchaseTaxes.NONE, PurchaseTaxes::plus));
    }

    /** A credit note subtracts. */
    static BigDecimal signedAmount(Row row, BigDecimal amount) {
        return CREDIT_NOTE.equals(row.paymentForm()) ? amount.negate() : amount;
    }

    private static List<Withheld> withheld(YearMonth month, Source source) {
        var all = Stream.concat(source.payments().stream().map(SupplierPayment::getWithholding),
            source.purchases().stream().filter(purchase -> YearMonth.from(purchase.getDocumentDate()).equals(month))
                .map(Purchase::getCashWithholding)).filter(withholding -> withholding != null).toList();
        record Key(WithholdingConcept concept, BigDecimal rate) {}
        var totals = new TreeMap<Key, Withheld>(Comparator.comparing(Key::concept).thenComparing(Key::rate));
        for (var withholding : all) {
            for (var tax : Stream.of(
                    new Withheld(withholding.getIsrConcept(), withholding.getIsrRate(), withholding.getIsrBase(),
                        withholding.getIsrAmount()),
                    new Withheld(withholding.getItbisConcept(), withholding.getItbisRate(), withholding.getItbisBase(),
                        withholding.getItbisAmount())).toList()) {
                if (tax.concept() == null) continue;
                totals.merge(new Key(tax.concept(), tax.rate()), tax, (left, right) ->
                    new Withheld(left.concept(), left.rate(), left.base().add(right.base()),
                        left.amount().add(right.amount())));
            }
        }
        return List.copyOf(totals.values());
    }

    private static boolean withheld(Withholding withholding) {
        return withholding != null && withholding.getTotal().signum() > 0;
    }

    private static <T> BigDecimal sum(Collection<T> items, Function<T, BigDecimal> amount) {
        return items.stream().map(amount).reduce(PurchaseCalculator.ZERO, BigDecimal::add);
    }
}
