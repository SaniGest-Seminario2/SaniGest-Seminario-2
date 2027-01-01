package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.report.It1SalesTotals.Lines;
import com.sanigest.billing.dtos.report.It1SalesTotals.Notes;
import com.sanigest.billing.dtos.report.It1SalesTotals.Sales;
import com.sanigest.billing.dtos.report.Report607.PaymentForms;
import com.sanigest.billing.dtos.report.SalesIt1.Bases;
import com.sanigest.billing.dtos.report.SalesIt1.Counted;
import com.sanigest.billing.entity.embeddable.It1Entries;
import com.sanigest.billing.enums.type.IncomeType;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.ProductType;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** How sales are split among the IT-1 boxes (docs/tax-report-it1.md). No data access. */
public final class SalesIt1Policy {

    private static final BigDecimal GENERAL = new BigDecimal("18");
    private static final BigDecimal REDUCED = new BigDecimal("16");
    static final int MAX_COUNT = 1_000_000;

    private SalesIt1Policy() {}

    public static Counted countAndSum(List<Sales> sales, InvoiceReceiptType type) {
        return sales.stream().filter(salesTotal -> salesTotal.type() == type)
            .map(salesTotal -> new Counted((int) salesTotal.count(), salesTotal.net()))
            .reduce(Counted.NONE, Counted::plus);
    }

    public static Counted countAndSum(List<Notes> notes, Predicate<Notes> which) {
        return notes.stream().filter(which).map(notesTotal -> new Counted((int) notesTotal.count(), notesTotal.net()))
            .reduce(Counted.NONE, Counted::plus);
    }

    public static boolean isLate(Notes notes) {
        return Boolean.TRUE.equals(notes.late());
    }

    public static PaymentForms paymentForms(List<Sales> sales) {
        return sales.stream().map(salesTotal -> Report607Policy.paymentForms(salesTotal.condition(),
            salesTotal.method(), salesTotal.total()))
            .reduce(PaymentForms.NONE, PaymentForms::plus);
    }

    /** Sales minus notes up to 30 days old: it adds up to the same as the period's total operations. Only types with an amount. */
    public static Map<IncomeType, BigDecimal> incomeByType(List<Sales> sales, List<Notes> notes) {
        var income = new EnumMap<IncomeType, BigDecimal>(IncomeType.class);
        sales.forEach(salesTotal -> income.merge(orDefault(salesTotal.incomeType()), salesTotal.net(),
            BigDecimal::add));
        notes.stream().filter(notesTotal -> !isLate(notesTotal))
            .forEach(notesTotal -> income.merge(orDefault(notesTotal.incomeType()), notesTotal.net().negate(),
                BigDecimal::add));
        income.values().removeIf(amount -> amount.signum() == 0);
        return income;
    }

    public static Bases calculateBases(List<Lines> sold, List<Lines> credited) {
        BigDecimal assets = netAmount(sold, credited, lines -> isAsset(lines));
        BigDecimal services = netAmount(sold, credited,
            lines -> lines.rate().signum() > 0 && lines.productType() == ProductType.SERVICE);
        BigDecimal goods = netAmount(sold, credited,
            lines -> lines.rate().signum() > 0 && lines.productType() == ProductType.PRODUCT);
        return new Bases(netAmount(sold, credited, lines -> is(lines, GENERAL) && !isAsset(lines)),
            netAmount(sold, credited, lines -> is(lines, REDUCED)),
            assets, netAmount(sold, credited, lines -> lines.rate().signum() == 0 && !isByDestination(lines)),
            netAmount(sold, credited, SalesIt1Policy::isByDestination), services.compareTo(goods) > 0,
            sold.stream().map(Lines::itbis).reduce(BigDecimal.ZERO, BigDecimal::add)
                .subtract(credited.stream().map(Lines::itbis).reduce(BigDecimal.ZERO, BigDecimal::add)));
    }

    public static void validate(It1Entries entries, ValidationErrors errors) {
        entries.amounts().forEach((field, amount) -> {
            if (amount.stripTrailingZeros().scale() > 2) errors.reject(field, PaymentPolicy.AMOUNT_DECIMALS);
            else if (amount.compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) errors.reject(field, "overMaximum");
        });
        if (entries.adjustmentCount() < 0 || entries.adjustmentCount() > MAX_COUNT) {
            errors.reject("adjustmentCount", "between(min=0|max=" + MAX_COUNT + ")");
        } else if ((entries.adjustmentCount() == 0) != (entries.adjustmentAmount().signum() == 0)) {
            errors.reject("adjustmentCount", "countAndAmountTogether");
        }
    }

    private static BigDecimal netAmount(List<Lines> sold, List<Lines> credited, Predicate<Lines> which) {
        return sum(sold, which).subtract(sum(credited, which));
    }

    private static BigDecimal sum(List<Lines> lines, Predicate<Lines> which) {
        return lines.stream().filter(which).map(Lines::net).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** The form taxes assets only at 18%; one at 16% goes with the other operations at that rate. */
    private static boolean isAsset(Lines lines) {
        return lines.incomeType() == IncomeType.ASSET_SALE && is(lines, GENERAL);
    }

    /** An exempt product is also exempt for a special regime: it goes with the other exempt ones. */
    private static boolean isByDestination(Lines lines) {
        return lines.receiptType() == InvoiceReceiptType.REGIMEN_ESPECIAL && !lines.itbisExempt();
    }

    private static boolean is(Lines lines, BigDecimal rate) {
        return lines.rate().compareTo(rate) == 0;
    }

    private static IncomeType orDefault(IncomeType type) {
        return type == null ? IncomeType.OPERATIONS : type;
    }
}
