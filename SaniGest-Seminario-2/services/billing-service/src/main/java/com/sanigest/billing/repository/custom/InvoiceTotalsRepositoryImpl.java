package com.sanigest.billing.repository.custom;

import com.sanigest.billing.dtos.query.InvoiceQuery;
import com.sanigest.billing.dtos.summary.InvoiceTotals;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;
import com.sanigest.billing.utils.specification.InvoiceSpecifications;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Root;

import java.math.BigDecimal;

/** Fragment implementation: {@code SELECT SUM(total − credited), SUM(balance), COUNT(*) ... WHERE status = 'ISSUED'}. */
public class InvoiceTotalsRepositoryImpl implements InvoiceTotalsRepository {

    private final EntityManager entityManager;

    InvoiceTotalsRepositoryImpl(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public InvoiceTotals calculateTotals(InvoiceQuery query) {
        var criteriaBuilder = entityManager.getCriteriaBuilder();
        var criteria = criteriaBuilder.createTupleQuery();
        var root = criteria.from(Invoice.class);
        var predicate = criteriaBuilder.and(
            InvoiceSpecifications.matching(query).toPredicate(root, criteria, criteriaBuilder),
            criteriaBuilder.equal(root.get("status"), InvoiceStatus.ISSUED));
        criteria.select(criteriaBuilder.tuple(criteriaBuilder.sum(netTotal(root, criteriaBuilder)),
            criteriaBuilder.sum(root.<BigDecimal>get("balance")),
                criteriaBuilder.count(root)))
            .where(predicate);
        var row = entityManager.createQuery(criteria).getSingleResult();
        BigDecimal invoiced = toCents(row.get(0, BigDecimal.class));
        BigDecimal outstanding = toCents(row.get(1, BigDecimal.class));
        Long count = row.get(2, Long.class);
        return new InvoiceTotals(invoiced, invoiced.subtract(outstanding), outstanding, count == null ? 0 : count);
    }

    /** The invoice's total minus its credit notes. */
    public static Expression<BigDecimal> netTotal(Root<Invoice> invoice, CriteriaBuilder criteriaBuilder) {
        return criteriaBuilder.diff(invoice.<BigDecimal>get("total"),
            criteriaBuilder.coalesce(invoice.<BigDecimal>get("credited"), BigDecimal.ZERO));
    }

    private static BigDecimal toCents(BigDecimal value) {
        return InvoiceCalculator.roundToCents(value == null ? BigDecimal.ZERO : value);
    }
}
