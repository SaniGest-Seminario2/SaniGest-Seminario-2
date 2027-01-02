package com.sanigest.billing.repository.query;

import com.sanigest.billing.dtos.query.SaleQuery;
import com.sanigest.billing.dtos.summary.SaleTotals;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.repository.custom.InvoiceTotalsRepositoryImpl;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;
import com.sanigest.billing.utils.specification.SaleSpecifications;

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

    public SaleTotals calculateTotals(SaleQuery query) {
        var criteriaBuilder = entityManager.getCriteriaBuilder();
        var criteria = criteriaBuilder.createTupleQuery();
        var root = criteria.from(Invoice.class);
        Expression<BigDecimal> total = InvoiceTotalsRepositoryImpl.netTotal(root, criteriaBuilder);
        // A voided sale (credited in full) does not count: it would lower the average ticket.
        var annulled = criteriaBuilder.and(criteriaBuilder.equal(total, BigDecimal.ZERO),
            criteriaBuilder.gt(root.<BigDecimal>get("credited"), BigDecimal.ZERO));
        Path<PaymentCondition> condition = root.get("paymentCondition");
        criteria.select(criteriaBuilder.tuple(
                criteriaBuilder.sum(total),
                sumWhen(criteriaBuilder, criteriaBuilder.equal(condition, PaymentCondition.CASH), total),
                sumWhen(criteriaBuilder, criteriaBuilder.equal(condition, PaymentCondition.CREDIT), total),
                criteriaBuilder.sum(criteriaBuilder.<Long>selectCase().when(annulled, 0L).otherwise(1L)),
                criteriaBuilder.sum(root.<BigDecimal>get("balance"))))
            .where(SaleSpecifications.matching(query).toPredicate(root, criteria, criteriaBuilder));
        var row = entityManager.createQuery(criteria).getSingleResult();
        Long count = row.get(3, Long.class);
        return SaleTotals.of(toCents(row.get(0, BigDecimal.class)), toCents(row.get(1, BigDecimal.class)),
            toCents(row.get(2, BigDecimal.class)), count == null ? 0 : count, toCents(row.get(4, BigDecimal.class)));
    }

    private static Expression<BigDecimal> sumWhen(CriteriaBuilder criteriaBuilder,
        jakarta.persistence.criteria.Predicate condition,
            Expression<BigDecimal> value) {
        return criteriaBuilder.sum(criteriaBuilder.<BigDecimal>selectCase().when(condition, value)
            .otherwise(BigDecimal.ZERO));
    }

    private static BigDecimal toCents(BigDecimal value) {
        return InvoiceCalculator.roundToCents(value == null ? BigDecimal.ZERO : value);
    }
}
