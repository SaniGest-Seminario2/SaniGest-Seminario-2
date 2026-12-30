package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.PurchasesIt1;
import com.sanigest.purchasing.dtos.PurchasesIt1.Split;
import com.sanigest.purchasing.dtos.PurchasesIt1.Withheld;
import com.sanigest.purchasing.dtos.Report606;
import com.sanigest.purchasing.dtos.Report606.Kind;
import com.sanigest.purchasing.dtos.Report606.Row;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.PurchaseLine;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.entity.Withholding;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** How the purchases and the withholdings are split among the IT-1's boxes (docs/tax-report-it1.md). Without data access. */
public final class PurchasesIt1Policy {

    /** Purchase receipt: the supplier is not registered as a taxpayer. */
    private static final Set<String> INFORMAL = Set.of("B11", "E41");
    private static final BigDecimal REDUCED = new BigDecimal("16");
    private static final int COMPANY_TAX_ID = 9;
    private static final Split NONE = new Split(PurchaseCalculator.ZERO, PurchaseCalculator.ZERO);

    private enum Box { INDIVIDUALS, COMPANIES_FULL, COMPANIES_PARTIAL, SIMPLIFIED_18, SIMPLIFIED_16, INFORMAL_18, INFORMAL_16 }

    private PurchasesIt1Policy() {}

    /** @param report the 606 built with {@code source} */
    public static PurchasesIt1 build(Report606 report, Report606Policy.Source source) {
        var sent = report.rows().stream().filter(r -> r.kind() != Kind.WITHHOLDING && r.problems().isEmpty()).toList();
        BigDecimal leftOut = report.rows().stream().filter(r -> r.kind() != Kind.WITHHOLDING && !r.problems().isEmpty())
            .map(r -> Report606Policy.signed(r, r.itbisAdvance())).reduce(PurchaseCalculator.ZERO, BigDecimal::add);
        var proportional = sum(sent, r -> r.taxes().itbisProportional());
        return new PurchasesIt1(report.month(), sum(sent, r -> r.taxes().itbisToCost()),
            sum(sent, Row::itbisAdvance).minus(proportional), proportional, leftOut, report.drafts(),
            withheld(report.month(), source));
    }

    private static Split sum(List<Row> rows, Function<Row, BigDecimal> itbis) {
        return rows.stream().map(r -> split(Report606Policy.signed(r, itbis.apply(r)), r.services(), r.invoiced()))
            .reduce(NONE, Split::plus);
    }

    /** A document does not say which ITBIS belongs to its services: it is split according to the amount. */
    private static Split split(BigDecimal itbis, BigDecimal services, BigDecimal invoiced) {
        BigDecimal ofServices = share(itbis, services, invoiced);
        return new Split(itbis.subtract(ofServices), ofServices);
    }

    private static Withheld withheld(YearMonth month, Report606Policy.Source source) {
        var purchases = source.purchases().stream().collect(Collectors.toMap(Purchase::getId, Function.identity()));
        var boxes = new EnumMap<Box, BigDecimal>(Box.class);
        for (var payment : source.payments()) {
            classify(purchases.get(payment.getPurchaseId()), payment.getWithholding(), source.suppliers(), boxes);
        }
        for (var purchase : source.purchases()) {
            if (YearMonth.from(purchase.getDocumentDate()).equals(month)) {
                classify(purchase, purchase.getCashWithholding(), source.suppliers(), boxes);
            }
        }
        Function<Box, BigDecimal> of = box -> boxes.getOrDefault(box, PurchaseCalculator.ZERO);
        return new Withheld(of.apply(Box.INDIVIDUALS), of.apply(Box.COMPANIES_FULL), of.apply(Box.COMPANIES_PARTIAL),
            of.apply(Box.SIMPLIFIED_18), of.apply(Box.SIMPLIFIED_16), of.apply(Box.INFORMAL_18), of.apply(Box.INFORMAL_16));
    }

    private static void classify(Purchase purchase, Withholding w, Map<?, Supplier> suppliers, Map<Box, BigDecimal> boxes) {
        if (w == null || w.getItbisConcept() == null) return;
        switch (w.getItbisConcept()) {
            case ITBIS_SECURITY -> boxes.merge(Box.COMPANIES_FULL, w.getItbisAmount(), BigDecimal::add);
            case ITBIS_PROFESSIONAL -> boxes.merge(Box.COMPANIES_PARTIAL, w.getItbisAmount(), BigDecimal::add);
            default -> full(purchase, w.getItbisAmount(), suppliers.get(purchase.getSupplierId()), boxes);
        }
    }

    /**
     * All the ITBIS: from a natural person for their services, from an informal supplier for their goods or from one under the
     * RST. SaniGest does not know who is under the RST: it is a company, or whoever sells goods with a tax credit receipt,
     * because nothing is withheld from the others.
     */
    private static void full(Purchase purchase, BigDecimal amount, Supplier supplier, Map<Box, BigDecimal> boxes) {
        boolean informal = purchase.getNcf() != null && INFORMAL.contains(purchase.getNcf().substring(0, 3));
        boolean company = supplier != null && supplier.getTaxId() != null && supplier.getTaxId().length() == COMPANY_TAX_ID;
        var parts = split(amount, purchase.getServicesAmount(), purchase.getServicesAmount().add(purchase.getGoodsAmount()));
        BigDecimal byRate = parts.goods();
        if (informal || !company) boxes.merge(Box.INDIVIDUALS, parts.services(), BigDecimal::add);
        else byRate = amount;
        BigDecimal reduced = share(byRate, reducedItbis(purchase), purchase.getItbis());
        boxes.merge(informal ? Box.INFORMAL_16 : Box.SIMPLIFIED_16, reduced, BigDecimal::add);
        boxes.merge(informal ? Box.INFORMAL_18 : Box.SIMPLIFIED_18, byRate.subtract(reduced), BigDecimal::add);
    }

    /** The ITBIS invoiced at 16 %. */
    private static BigDecimal reducedItbis(Purchase p) {
        if (p.getExpenseItbisRate() != null) return isReduced(p.getExpenseItbisRate()) ? p.getItbis() : PurchaseCalculator.ZERO;
        return p.getLines().stream().filter(l -> isReduced(l.getItbisRate())).map(PurchaseLine::getItbis)
            .reduce(PurchaseCalculator.ZERO, BigDecimal::add);
    }

    private static boolean isReduced(BigDecimal rate) {
        return rate.compareTo(REDUCED) == 0;
    }

    private static BigDecimal share(BigDecimal amount, BigDecimal part, BigDecimal whole) {
        return whole.signum() == 0 ? PurchaseCalculator.ZERO : amount.multiply(part).divide(whole, 2, RoundingMode.HALF_UP);
    }
}
