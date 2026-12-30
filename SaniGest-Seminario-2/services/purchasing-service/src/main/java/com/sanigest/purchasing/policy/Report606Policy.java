package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.Report606;
import com.sanigest.purchasing.dtos.Report606.Excluded;
import com.sanigest.purchasing.dtos.Report606.Kind;
import com.sanigest.purchasing.dtos.Report606.Problem;
import com.sanigest.purchasing.dtos.Report606.Reason;
import com.sanigest.purchasing.dtos.Report606.Row;
import com.sanigest.purchasing.dtos.Report606.Totals;
import com.sanigest.purchasing.dtos.Report606.Withheld;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.PurchaseTaxes;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.entity.SupplierPayment;
import com.sanigest.purchasing.entity.Withholding;
import com.sanigest.purchasing.enums.PaymentCondition;
import com.sanigest.purchasing.enums.SupplierNoteKind;
import com.sanigest.purchasing.enums.SupplierPaymentMethod;
import com.sanigest.purchasing.enums.WithholdingConcept;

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
            var reason = exclusion(purchase);
            boolean withheldNow = paid.stream().anyMatch(p -> withheld(p.getWithholding()));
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
        var checked = checked(rows);
        return new Report606(month, own, checked, totals(checked), excluded, source.drafts(), withheld(month, source));
    }

    /** {@code null} if it goes in the 606. The NCF rules: it is what the DGII sees. */
    private static Reason exclusion(Purchase purchase) {
        if (purchase.isOpeningBalance()) return Reason.OPENING_BALANCE;
        if (purchase.getNcf() == null) return Reason.WITHOUT_NCF;
        return CONSUMER.contains(series(purchase)) ? Reason.CONSUMER : null;
    }

    private static String series(Purchase purchase) {
        return purchase.getNcf().substring(0, 3);
    }

    private static String taxId(Purchase purchase, Map<UUID, Supplier> suppliers, String own) {
        if (PETTY_CASH.contains(series(purchase))) return own;
        var supplier = suppliers.get(purchase.getSupplierId());
        return supplier == null || !isTaxId(supplier.getTaxId()) ? null : supplier.getTaxId();
    }

    private static boolean isTaxId(String value) {
        return value != null && TAX_ID.matcher(value).matches();
    }

    private static Row purchaseRow(Kind kind, Purchase p, String taxId, List<SupplierPayment> payments,
            List<SupplierNote> notes) {
        boolean cash = p.getPaymentCondition() == PaymentCondition.CASH;
        var withholdings = cash ? Stream.ofNullable(p.getCashWithholding()).toList()
            : payments.stream().map(SupplierPayment::getWithholding).filter(w -> w != null).toList();
        // What was withheld requires the payment date. A partial payment without a withholding does not carry it: the document is
        // not paid yet.
        boolean paid = cash || !payments.isEmpty()
            && (withholdings.stream().anyMatch(Report606Policy::withheld) || settled(p, payments, notes));
        LocalDate paidOn = !paid ? null : cash ? p.getDocumentDate()
            : payments.stream().map(SupplierPayment::getPaymentDate).max(Comparator.naturalOrder()).orElseThrow();
        var methods = !paid ? List.<SupplierPaymentMethod>of() : cash ? Stream.ofNullable(p.getPaymentMethod()).toList()
            : payments.stream().map(SupplierPayment::getMethod).toList();
        BigDecimal isr = sum(withholdings, Withholding::getIsrAmount);
        return new Row(kind, p.getId(), p.getNumber(), p.getSupplierId(), p.getSupplierName(), taxId,
            p.getCostType().code(), p.getNcf(), null, p.getDocumentDate(), paidOn, p.getServicesAmount(),
            p.getGoodsAmount(), p.getItbis(), p.getTaxes(), sum(withholdings, Withholding::getItbisAmount),
            withholdings.stream().map(Withholding::getIsrConcept).filter(c -> c != null).findFirst()
                .filter(c -> isr.signum() > 0).map(WithholdingConcept::code).orElse(null),
            isr, paid ? form(methods) : ON_CREDIT, List.of());
    }

    /** Paid in full by the end of the month. It is only asked for the month's ones: all their earlier payments and notes are in it. */
    private static boolean settled(Purchase p, List<SupplierPayment> payments, List<SupplierNote> notes) {
        BigDecimal due = notes.stream()
            .map(n -> n.getKind() == SupplierNoteKind.DEBIT ? n.getTotal() : n.getTotal().negate())
            .reduce(p.getTotal(), BigDecimal::add);
        return due.compareTo(sum(payments, SupplierPayment::getAmount)) <= 0;
    }

    private static Row noteRow(SupplierNote n, Purchase p, String taxId, List<SupplierNote> history) {
        var previous = history.stream().takeWhile(other -> !other.getId().equals(n.getId())).toList();
        boolean credit = n.getKind() == SupplierNoteKind.CREDIT;
        boolean paid = !credit && n.getPaymentMethod() != null;
        return new Row(Kind.NOTE, p.getId(), n.getNumber(), p.getSupplierId(), p.getSupplierName(), taxId,
            p.getCostType().code(), n.getNcf(), p.getNcf(), n.getNoteDate(), paid ? n.getNoteDate() : null,
            n.getServicesAmount(), n.getGoodsAmount(), n.getItbis(),
            p.getTaxes().ofNote(n.getKind(), n.getTaxes(), SupplierNotePolicy.itbisLeft(p, previous), n.getItbis(), p.getItbis()),
            PurchaseCalculator.ZERO, null, PurchaseCalculator.ZERO,
            credit ? CREDIT_NOTE : paid ? form(List.of(n.getPaymentMethod())) : ON_CREDIT, List.of());
    }

    /** Only the records from before it was requested lack a method: the DGII requires one and cash is declared. */
    private static String form(List<SupplierPaymentMethod> methods) {
        var forms = methods.stream().map(m -> switch (m) {
            case CASH -> CASH;
            case TRANSFER, CHECK -> BANK;
            case CARD -> CARD;
        }).distinct().toList();
        return forms.isEmpty() ? CASH : forms.size() == 1 ? forms.getFirst() : MIXED;
    }

    /** Of two rows with the same NCF from the same supplier, the second is the duplicate. */
    private static List<Row> checked(List<Row> rows) {
        var seen = new HashSet<String>();
        return rows.stream().map(r -> {
            var problems = new ArrayList<Problem>();
            if (r.taxId() == null) problems.add(Problem.TAX_ID);
            if (!NCF.matcher(r.ncf()).matches()) problems.add(Problem.NCF);
            if (r.invoiced().signum() <= 0) problems.add(Problem.AMOUNT);
            if (!seen.add((r.taxId() == null ? r.supplierId() : r.taxId()) + "|" + r.ncf())) problems.add(Problem.DUPLICATED);
            return new Row(r.kind(), r.purchaseId(), r.number(), r.supplierId(), r.supplierName(), r.taxId(), r.costType(),
                r.ncf(), r.modifiedNcf(), r.documentDate(), r.paidOn(), r.services(), r.goods(), r.itbis(), r.taxes(),
                r.itbisWithheld(), r.isrType(), r.isrWithheld(), r.paymentForm(), List.copyOf(problems));
        }).toList();
    }

    private static Totals totals(List<Row> rows) {
        var ofMonth = rows.stream().filter(r -> r.kind() != Kind.WITHHOLDING).toList();
        return new Totals(sum(ofMonth, r -> signed(r, r.invoiced())), sum(ofMonth, r -> signed(r, r.itbis())),
            sum(rows, Row::itbisWithheld), sum(rows, Row::isrWithheld),
            ofMonth.stream().map(r -> CREDIT_NOTE.equals(r.paymentForm()) ? r.taxes().negate() : r.taxes())
                .reduce(PurchaseTaxes.NONE, PurchaseTaxes::plus));
    }

    /** A credit note subtracts. */
    static BigDecimal signed(Row row, BigDecimal amount) {
        return CREDIT_NOTE.equals(row.paymentForm()) ? amount.negate() : amount;
    }

    private static List<Withheld> withheld(YearMonth month, Source source) {
        var all = Stream.concat(source.payments().stream().map(SupplierPayment::getWithholding),
            source.purchases().stream().filter(p -> YearMonth.from(p.getDocumentDate()).equals(month))
                .map(Purchase::getCashWithholding)).filter(w -> w != null).toList();
        record Key(WithholdingConcept concept, BigDecimal rate) {}
        var totals = new TreeMap<Key, Withheld>(Comparator.comparing(Key::concept).thenComparing(Key::rate));
        for (var w : all) {
            for (var tax : Stream.of(
                    new Withheld(w.getIsrConcept(), w.getIsrRate(), w.getIsrBase(), w.getIsrAmount()),
                    new Withheld(w.getItbisConcept(), w.getItbisRate(), w.getItbisBase(), w.getItbisAmount())).toList()) {
                if (tax.concept() == null) continue;
                totals.merge(new Key(tax.concept(), tax.rate()), tax, (a, b) ->
                    new Withheld(a.concept(), a.rate(), a.base().add(b.base()), a.amount().add(b.amount())));
            }
        }
        return List.copyOf(totals.values());
    }

    private static boolean withheld(Withholding w) {
        return w != null && w.getTotal().signum() > 0;
    }

    private static <T> BigDecimal sum(Collection<T> items, Function<T, BigDecimal> amount) {
        return items.stream().map(amount).reduce(PurchaseCalculator.ZERO, BigDecimal::add);
    }
}
