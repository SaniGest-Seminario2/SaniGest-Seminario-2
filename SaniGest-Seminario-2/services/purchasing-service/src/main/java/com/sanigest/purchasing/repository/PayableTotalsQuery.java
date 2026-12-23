package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.PayableQuery;
import com.sanigest.purchasing.dtos.PayableTotals;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierPayment;
import com.sanigest.purchasing.enums.PayableAging;
import com.sanigest.purchasing.policy.PurchaseCalculator;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.UUID;

import org.springframework.stereotype.Repository;

/**
 * Totales del listado de cuentas por pagar: los saldos por tramo en una sola consulta
 * ({@code SUM(CASE WHEN ... THEN balance ELSE 0 END)}) y "Pagado en el período" en otra, sobre los pagos.
 */
@Repository
public class PayableTotalsQuery {

    private final EntityManager entityManager;

    public PayableTotalsQuery(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public PayableTotals totals(PayableQuery query) {
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createTupleQuery();
        var root = criteria.from(Purchase.class);
        Path<BigDecimal> balance = root.get("balance");
        Path<LocalDate> dueDate = root.get("dueDate");
        var selections = new ArrayList<Expression<BigDecimal>>();
        selections.add(cb.sum(balance));
        for (var aging : PayableAging.values()) {
            selections.add(sumWhen(cb, PayableSpecifications.inAging(aging, dueDate, query.today(), cb), balance));
        }
        criteria.multiselect(new ArrayList<>(selections))
            .where(PayableSpecifications.matching(query).toPredicate(root, criteria, cb));
        var row = entityManager.createQuery(criteria).getSingleResult();

        BigDecimal outstanding = money(row.get(0, BigDecimal.class));
        BigDecimal current = money(row.get(1, BigDecimal.class));
        return new PayableTotals(outstanding, outstanding.subtract(current), current,
            money(row.get(2, BigDecimal.class)), money(row.get(3, BigDecimal.class)),
            money(row.get(4, BigDecimal.class)), money(row.get(5, BigDecimal.class)), paidInRange(query));
    }

    /** Pagos con fecha en [from, to] (sin límite si faltan) de los registros del alcance. */
    private BigDecimal paidInRange(PayableQuery query) {
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createQuery(BigDecimal.class);
        var payment = criteria.from(SupplierPayment.class);
        var purchases = criteria.subquery(UUID.class);
        var purchase = purchases.from(Purchase.class);
        purchases.select(purchase.get("id"))
            .where(PayableSpecifications.scope(query).toPredicate(purchase, criteria, cb));
        var predicates = new ArrayList<Predicate>();
        predicates.add(cb.equal(payment.get("companyId"), query.companyId()));
        predicates.add(payment.get("purchaseId").in(purchases));
        Path<LocalDate> date = payment.get("paymentDate");
        if (query.from() != null) predicates.add(cb.greaterThanOrEqualTo(date, query.from()));
        if (query.to() != null) predicates.add(cb.lessThanOrEqualTo(date, query.to()));
        criteria.select(cb.sum(payment.<BigDecimal>get("amount"))).where(predicates.toArray(Predicate[]::new));
        return money(entityManager.createQuery(criteria).getSingleResult());
    }

    private static Expression<BigDecimal> sumWhen(CriteriaBuilder cb, Predicate condition, Path<BigDecimal> value) {
        return cb.sum(cb.<BigDecimal>selectCase().when(condition, value).otherwise(BigDecimal.ZERO));
    }

    private static BigDecimal money(BigDecimal value) {
        return PurchaseCalculator.round2(value == null ? BigDecimal.ZERO : value);
    }
}
