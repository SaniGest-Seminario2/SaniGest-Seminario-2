package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.AgingBalances;
import com.sanigest.billing.dtos.CustomerAging;
import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.ReceivableQuery;
import com.sanigest.billing.dtos.ReceivableTotals;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Payment;
import com.sanigest.billing.enums.ReceivableAging;
import com.sanigest.billing.policy.InvoiceCalculator;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Selection;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Repository;

/**
 * Totals of the accounts receivable list: the balances per bucket in a single query
 * ({@code SUM(CASE WHEN ... THEN balance ELSE 0 END)}) and "Cobrado en el período" in another, over the
 * collections.
 */
@Repository
public class ReceivableTotalsQuery {

    private final EntityManager entityManager;

    public ReceivableTotalsQuery(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public ReceivableTotals totals(ReceivableQuery query) {
        var b = balances(query);
        return new ReceivableTotals(b.outstanding(), b.overdue(), b.current(), b.d1To30(), b.d31To60(), b.d61To90(),
            b.d90Plus(), collectedInRange(query));
    }

    /** Balance of the whole filter, by bucket. */
    public AgingBalances balances(ReceivableQuery query) {
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createTupleQuery();
        var root = criteria.from(Invoice.class);
        criteria.select(cb.tuple(new ArrayList<>(balanceSums(query, root, cb))))
            .where(ReceivableSpecifications.matching(query).toPredicate(root, criteria, cb));
        return balances(entityManager.createQuery(criteria).getSingleResult(), 0);
    }

    /**
     * The same balances grouped by customer, from highest to lowest balance. It groups by id: if the name changed
     * between documents, it is still a single row.
     */
    public PageResult<CustomerAging> byCustomer(ReceivableQuery query) {
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createTupleQuery();
        var root = criteria.from(Invoice.class);
        Path<UUID> id = root.get("customerId");
        Path<BigDecimal> balance = root.get("balance");
        var selections = new ArrayList<Selection<?>>();
        selections.add(id);
        selections.add(cb.greatest(root.<String>get("customerName")));
        selections.addAll(balanceSums(query, root, cb));
        criteria.select(cb.tuple(selections))
            .where(ReceivableSpecifications.matching(query).toPredicate(root, criteria, cb))
            .groupBy(id)
            .orderBy(cb.desc(cb.sum(balance)), cb.asc(id));
        var items = entityManager.createQuery(criteria)
            .setFirstResult(query.page() * query.size()).setMaxResults(query.size())
            .getResultList().stream()
            .map(row -> new CustomerAging(row.get(0, UUID.class), row.get(1, String.class), balances(row, 2)))
            .toList();

        var counting = cb.createQuery(Long.class);
        var counted = counting.from(Invoice.class);
        counting.select(cb.countDistinct(counted.get("customerId")))
            .where(ReceivableSpecifications.matching(query).toPredicate(counted, counting, cb));
        long total = entityManager.createQuery(counting).getSingleResult();
        return new PageResult<>(items, query.page(), query.size(), total, (int) Math.ceilDiv(total, query.size()));
    }

    /** Total balance and one per bucket, in the order of {@link ReceivableAging}. */
    private static List<Expression<BigDecimal>> balanceSums(ReceivableQuery query, Root<Invoice> root,
            CriteriaBuilder cb) {
        Path<BigDecimal> balance = root.get("balance");
        Path<LocalDate> dueDate = root.get("dueDate");
        var sums = new ArrayList<Expression<BigDecimal>>();
        sums.add(cb.sum(balance));
        for (var aging : ReceivableAging.values()) {
            sums.add(sumWhen(cb, ReceivableSpecifications.inAging(aging, dueDate, query.today(), cb), balance));
        }
        return sums;
    }

    /** Reads {@link #balanceSums} starting at column {@code first}. */
    private static AgingBalances balances(Tuple row, int first) {
        return new AgingBalances(money(row.get(first, BigDecimal.class)), money(row.get(first + 1, BigDecimal.class)),
            money(row.get(first + 2, BigDecimal.class)), money(row.get(first + 3, BigDecimal.class)),
            money(row.get(first + 4, BigDecimal.class)), money(row.get(first + 5, BigDecimal.class)));
    }

    /** Collections dated in [from, to] (no limit if missing) of the invoices in scope. */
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
