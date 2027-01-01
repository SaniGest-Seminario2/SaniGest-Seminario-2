package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.report.PurchasesIt1;
import com.sanigest.purchasing.dtos.report.PurchasesIt1.Split;
import com.sanigest.purchasing.dtos.report.PurchasesIt1.Withheld;
import com.sanigest.purchasing.dtos.report.Report606;
import com.sanigest.purchasing.dtos.report.Report606.Kind;
import com.sanigest.purchasing.dtos.report.Report606.Row;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.entity.embeddable.PurchaseLine;
import com.sanigest.purchasing.entity.embeddable.Withholding;
import com.sanigest.purchasing.utils.calculator.PurchaseCalculator;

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
        var sent = report.rows().stream().filter(row -> row.kind() != Kind.WITHHOLDING && row.problems().isEmpty())
            .toList();
        BigDecimal leftOut = report.rows().stream()
            .filter(row -> row.kind() != Kind.WITHHOLDING && !row.problems().isEmpty())
            .map(row -> Report606Policy.signedAmount(row, row.itbisAdvance()))
            .reduce(PurchaseCalculator.ZERO, BigDecimal::add);
        var proportional = sum(sent, row -> row.taxes().itbisProportional());
        return new PurchasesIt1(report.month(), sum(sent, row -> row.taxes().itbisToCost()),
            sum(sent, Row::itbisAdvance).minus(proportional), proportional, leftOut, report.drafts(),
            calculateWithheld(report.month(), source));
    }

    private static Split sum(List<Row> rows, Function<Row, BigDecimal> itbis) {
        return rows.stream().map(row -> split(Report606Policy.signedAmount(row, itbis.apply(row)), row.services(),
            row.invoiced()))
            .reduce(NONE, Split::plus);
    }

    /** A document does not say which ITBIS belongs to its services: it is split according to the amount. */
    private static Split split(BigDecimal itbis, BigDecimal services, BigDecimal invoiced) {
        BigDecimal ofServices = share(itbis, services, invoiced);
        return new Split(itbis.subtract(ofServices), ofServices);
    }

    private static Withheld calculateWithheld(YearMonth month, Report606Policy.Source source) {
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
        Function<Box, BigDecimal> amountOf = wantedBox -> boxes.getOrDefault(wantedBox, PurchaseCalculator.ZERO);
        return new Withheld(amountOf.apply(Box.INDIVIDUALS), amountOf.apply(Box.COMPANIES_FULL),
            amountOf.apply(Box.COMPANIES_PARTIAL),
            amountOf.apply(Box.SIMPLIFIED_18), amountOf.apply(Box.SIMPLIFIED_16), amountOf.apply(Box.INFORMAL_18),
            amountOf.apply(Box.INFORMAL_16));
    }

    private static void classify(Purchase purchase, Withholding withholding, Map<?, Supplier> suppliers,
        Map<Box, BigDecimal> boxes) {
        if (withholding == null || withholding.getItbisConcept() == null) return;
        switch (withholding.getItbisConcept()) {
            case ITBIS_SECURITY -> boxes.merge(Box.COMPANIES_FULL, withholding.getItbisAmount(), BigDecimal::add);
            case ITBIS_PROFESSIONAL -> boxes.merge(Box.COMPANIES_PARTIAL, withholding.getItbisAmount(),
                BigDecimal::add);
            default -> addFullWithholding(purchase, withholding.getItbisAmount(),
                suppliers.get(purchase.getSupplierId()), boxes);
        }
    }

    /**
     * All the ITBIS: from a natural person for their services, from an informal supplier for their goods or from one under the
     * RST. SaniGest does not know who is under the RST: it is a company, or whoever sells goods with a tax credit receipt,
     * because nothing is withheld from the others.
     */
    private static void addFullWithholding(Purchase purchase, BigDecimal amount, Supplier supplier,
        Map<Box, BigDecimal> boxes) {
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
    private static BigDecimal reducedItbis(Purchase purchase) {
        if (purchase.getExpenseItbisRate() != null) return isReduced(purchase.getExpenseItbisRate())
            ? purchase.getItbis() : PurchaseCalculator.ZERO;
        return purchase.getLines().stream().filter(purchaseLine -> isReduced(purchaseLine.getItbisRate()))
            .map(PurchaseLine::getItbis)
            .reduce(PurchaseCalculator.ZERO, BigDecimal::add);
    }

    private static boolean isReduced(BigDecimal rate) {
        return rate.compareTo(REDUCED) == 0;
    }

    private static BigDecimal share(BigDecimal amount, BigDecimal part, BigDecimal whole) {
        return whole.signum() == 0 ? PurchaseCalculator.ZERO : amount.multiply(part).divide(whole, 2, RoundingMode.HALF_UP);
    }
}
