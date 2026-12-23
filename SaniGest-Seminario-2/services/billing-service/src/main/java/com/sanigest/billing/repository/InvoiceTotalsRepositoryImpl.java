package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.InvoiceQuery;
import com.sanigest.billing.dtos.InvoiceTotals;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.policy.InvoiceCalculator;

import jakarta.persistence.EntityManager;

import java.math.BigDecimal;

/** Implementación del fragmento: {@code SELECT SUM(total), SUM(balance), COUNT(*) ... WHERE status = 'ISSUED'}. */
class InvoiceTotalsRepositoryImpl implements InvoiceTotalsRepository {

    private final EntityManager entityManager;

    InvoiceTotalsRepositoryImpl(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public InvoiceTotals totals(InvoiceQuery query) {
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createTupleQuery();
        var root = criteria.from(Invoice.class);
        var predicate = cb.and(
            InvoiceSpecifications.matching(query).toPredicate(root, criteria, cb),
            cb.equal(root.get("status"), InvoiceStatus.ISSUED));
        criteria.multiselect(cb.sum(root.<BigDecimal>get("total")), cb.sum(root.<BigDecimal>get("balance")),
                cb.count(root))
            .where(predicate);
        var row = entityManager.createQuery(criteria).getSingleResult();
        BigDecimal invoiced = money(row.get(0, BigDecimal.class));
        BigDecimal outstanding = money(row.get(1, BigDecimal.class));
        Long count = row.get(2, Long.class);
        return new InvoiceTotals(invoiced, invoiced.subtract(outstanding), outstanding, count == null ? 0 : count);
    }

    private static BigDecimal money(BigDecimal value) {
        return InvoiceCalculator.round2(value == null ? BigDecimal.ZERO : value);
    }
}
