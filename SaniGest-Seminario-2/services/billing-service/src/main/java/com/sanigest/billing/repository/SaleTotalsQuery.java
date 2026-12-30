package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.SaleQuery;
import com.sanigest.billing.dtos.SaleTotals;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.PaymentCondition;
import com.sanigest.billing.policy.InvoiceCalculator;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;

import java.math.BigDecimal;

import org.springframework.stereotype.Repository;

/**
 * Totals of the sales list in a single query: {@code SUM} of the total minus the credit notes, cash and credit with
 * {@code SUM(CASE WHEN ... THEN total ELSE 0 END)}, {@code COUNT} and {@code SUM(balance)}. The average ticket is divided in
 * Java with {@code BigDecimal} (HALF_UP), never in SQL or with floating point.
 */
@Repository
public class SaleTotalsQuery {

    private final EntityManager entityManager;

    public SaleTotalsQuery(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public SaleTotals totals(SaleQuery query) {
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createTupleQuery();
        var root = criteria.from(Invoice.class);
        Expression<BigDecimal> total = InvoiceTotalsRepositoryImpl.net(root, cb);
        // A voided sale (credited in full) does not count: it would lower the average ticket.
        var annulled = cb.and(cb.equal(total, BigDecimal.ZERO), cb.gt(root.<BigDecimal>get("credited"), BigDecimal.ZERO));
        Path<PaymentCondition> condition = root.get("paymentCondition");
        criteria.select(cb.tuple(
                cb.sum(total),
                sumWhen(cb, cb.equal(condition, PaymentCondition.CASH), total),
                sumWhen(cb, cb.equal(condition, PaymentCondition.CREDIT), total),
                cb.sum(cb.<Long>selectCase().when(annulled, 0L).otherwise(1L)),
                cb.sum(root.<BigDecimal>get("balance"))))
            .where(SaleSpecifications.matching(query).toPredicate(root, criteria, cb));
        var row = entityManager.createQuery(criteria).getSingleResult();
        Long count = row.get(3, Long.class);
        return SaleTotals.of(money(row.get(0, BigDecimal.class)), money(row.get(1, BigDecimal.class)),
            money(row.get(2, BigDecimal.class)), count == null ? 0 : count, money(row.get(4, BigDecimal.class)));
    }

    private static Expression<BigDecimal> sumWhen(CriteriaBuilder cb, jakarta.persistence.criteria.Predicate condition,
            Expression<BigDecimal> value) {
        return cb.sum(cb.<BigDecimal>selectCase().when(condition, value).otherwise(BigDecimal.ZERO));
    }

    private static BigDecimal money(BigDecimal value) {
        return InvoiceCalculator.round2(value == null ? BigDecimal.ZERO : value);
    }
}
