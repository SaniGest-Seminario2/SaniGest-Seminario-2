package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.ReceivableQuery;
import com.sanigest.billing.dtos.ReceivableTotals;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Payment;
import com.sanigest.billing.enums.ReceivableAging;
import com.sanigest.billing.policy.InvoiceCalculator;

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
 * Totales del listado de cuentas por cobrar: los saldos por tramo en una sola consulta
 * ({@code SUM(CASE WHEN ... THEN balance ELSE 0 END)}) y "Cobrado en el período" en otra, sobre los cobros.
 */
@Repository
public class ReceivableTotalsQuery {

    private final EntityManager entityManager;

    public ReceivableTotalsQuery(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public ReceivableTotals totals(ReceivableQuery query) {
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createTupleQuery();
        var root = criteria.from(Invoice.class);
        Path<BigDecimal> balance = root.get("balance");
        Path<LocalDate> dueDate = root.get("dueDate");
        var selections = new ArrayList<Expression<BigDecimal>>();
        selections.add(cb.sum(balance));
        for (var aging : ReceivableAging.values()) {
            selections.add(sumWhen(cb, ReceivableSpecifications.inAging(aging, dueDate, query.today(), cb), balance));
        }
        criteria.multiselect(new ArrayList<>(selections))
            .where(ReceivableSpecifications.matching(query).toPredicate(root, criteria, cb));
        var row = entityManager.createQuery(criteria).getSingleResult();

        BigDecimal outstanding = money(row.get(0, BigDecimal.class));
        BigDecimal current = money(row.get(1, BigDecimal.class));
        return new ReceivableTotals(outstanding, outstanding.subtract(current), current,
            money(row.get(2, BigDecimal.class)), money(row.get(3, BigDecimal.class)),
            money(row.get(4, BigDecimal.class)), money(row.get(5, BigDecimal.class)), collectedInRange(query));
    }

    /** Cobros con fecha en [from, to] (sin límite si faltan) de las facturas del alcance. */
    private BigDecimal collectedInRange(ReceivableQuery query) {
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createQuery(BigDecimal.class);
        var payment = criteria.from(Payment.class);
        var invoices = criteria.subquery(UUID.class);
        var invoice = invoices.from(Invoice.class);
        invoices.select(invoice.get("id"))
            .where(ReceivableSpecifications.scope(query).toPredicate(invoice, criteria, cb));
        var predicates = new ArrayList<Predicate>();
        predicates.add(cb.equal(payment.get("companyId"), query.companyId()));
        predicates.add(payment.get("invoiceId").in(invoices));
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
        return InvoiceCalculator.round2(value == null ? BigDecimal.ZERO : value);
    }
}
