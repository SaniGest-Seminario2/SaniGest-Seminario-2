package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.Report607.PaymentForms;
import com.sanigest.billing.dtos.SalesIt1.Bases;
import com.sanigest.billing.dtos.SalesIt1.Counted;
import com.sanigest.billing.entity.It1Entries;
import com.sanigest.billing.enums.IncomeType;
import com.sanigest.billing.enums.InvoiceReceiptType;
import com.sanigest.billing.enums.ProductType;
import com.sanigest.billing.repository.It1SalesQuery.Lines;
import com.sanigest.billing.repository.It1SalesQuery.Notes;
import com.sanigest.billing.repository.It1SalesQuery.Sales;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** Cómo se reparten las ventas en las casillas del IT-1 (docs/tax-report-it1.md). Sin acceso a datos. */
public final class SalesIt1Policy {

    private static final BigDecimal GENERAL = new BigDecimal("18");
    private static final BigDecimal REDUCED = new BigDecimal("16");
    static final int MAX_COUNT = 1_000_000;

    private SalesIt1Policy() {}

    public static Counted counted(List<Sales> sales, InvoiceReceiptType type) {
        return sales.stream().filter(s -> s.type() == type).map(s -> new Counted((int) s.count(), s.net()))
            .reduce(Counted.NONE, Counted::plus);
    }

    public static Counted counted(List<Notes> notes, Predicate<Notes> which) {
        return notes.stream().filter(which).map(n -> new Counted((int) n.count(), n.net())).reduce(Counted.NONE, Counted::plus);
    }

    public static boolean isLate(Notes notes) {
        return Boolean.TRUE.equals(notes.late());
    }

    public static PaymentForms paymentForms(List<Sales> sales) {
        return sales.stream().map(s -> Report607Policy.paymentForms(s.condition(), s.method(), s.total()))
            .reduce(PaymentForms.NONE, PaymentForms::plus);
    }

    /** Ventas menos notas de hasta 30 días: suma lo mismo que el total de operaciones del período. Solo tipos con importe. */
    public static Map<IncomeType, BigDecimal> income(List<Sales> sales, List<Notes> notes) {
        var income = new EnumMap<IncomeType, BigDecimal>(IncomeType.class);
        sales.forEach(s -> income.merge(orDefault(s.incomeType()), s.net(), BigDecimal::add));
        notes.stream().filter(n -> !isLate(n))
            .forEach(n -> income.merge(orDefault(n.incomeType()), n.net().negate(), BigDecimal::add));
        income.values().removeIf(amount -> amount.signum() == 0);
        return income;
    }

    public static Bases bases(List<Lines> sold, List<Lines> credited) {
        BigDecimal assets = net(sold, credited, l -> isAsset(l));
        BigDecimal services = net(sold, credited, l -> l.rate().signum() > 0 && l.productType() == ProductType.SERVICE);
        BigDecimal goods = net(sold, credited, l -> l.rate().signum() > 0 && l.productType() == ProductType.PRODUCT);
        return new Bases(net(sold, credited, l -> is(l, GENERAL) && !isAsset(l)), net(sold, credited, l -> is(l, REDUCED)),
            assets, net(sold, credited, l -> l.rate().signum() == 0 && !isByDestination(l)),
            net(sold, credited, SalesIt1Policy::isByDestination), services.compareTo(goods) > 0,
            sold.stream().map(Lines::itbis).reduce(BigDecimal.ZERO, BigDecimal::add)
                .subtract(credited.stream().map(Lines::itbis).reduce(BigDecimal.ZERO, BigDecimal::add)));
    }

    public static void validate(It1Entries entries, ValidationErrors errors) {
        entries.amounts().forEach((field, amount) -> {
            if (amount.stripTrailingZeros().scale() > 2) errors.reject(field, PaymentPolicy.AMOUNT_DECIMALS);
            else if (amount.compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) errors.reject(field, "Excede el máximo permitido");
        });
        if (entries.adjustmentCount() < 0 || entries.adjustmentCount() > MAX_COUNT) {
            errors.reject("adjustmentCount", "Debe estar entre 0 y " + MAX_COUNT);
        } else if ((entries.adjustmentCount() == 0) != (entries.adjustmentAmount().signum() == 0)) {
            errors.reject("adjustmentCount", "Indica la cantidad y el monto, o ninguno");
        }
    }

    private static BigDecimal net(List<Lines> sold, List<Lines> credited, Predicate<Lines> which) {
        return sum(sold, which).subtract(sum(credited, which));
    }

    private static BigDecimal sum(List<Lines> lines, Predicate<Lines> which) {
        return lines.stream().filter(which).map(Lines::net).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** El formulario grava los activos solo al 18 %; uno al 16 % va con las demás operaciones a esa tasa. */
    private static boolean isAsset(Lines l) {
        return l.incomeType() == IncomeType.ASSET_SALE && is(l, GENERAL);
    }

    /** Un producto exento lo es también para un régimen especial: va con los demás exentos. */
    private static boolean isByDestination(Lines l) {
        return l.receiptType() == InvoiceReceiptType.REGIMEN_ESPECIAL && !l.itbisExempt();
    }

    private static boolean is(Lines l, BigDecimal rate) {
        return l.rate().compareTo(rate) == 0;
    }

    private static IncomeType orDefault(IncomeType type) {
        return type == null ? IncomeType.OPERATIONS : type;
    }
}
