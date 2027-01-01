package com.sanigest.billing.repository.query;

import com.sanigest.billing.dtos.query.ReceivableQuery;
import com.sanigest.billing.dtos.summary.AgingBalances;
import com.sanigest.billing.dtos.summary.CustomerAging;
import com.sanigest.billing.dtos.summary.ReceivableTotals;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Payment;
import com.sanigest.billing.enums.filter.ReceivableAging;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;
import com.sanigest.billing.utils.specification.ReceivableSpecifications;
import com.sanigest.paging.PageResult;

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

    public ReceivableTotals calculateTotals(ReceivableQuery query) {
        var agingBalances = calculateBalances(query);
        return new ReceivableTotals(agingBalances.outstanding(), agingBalances.overdue(), agingBalances.current(),
            agingBalances.d1To30(), agingBalances.d31To60(), agingBalances.d61To90(),
            agingBalances.d90Plus(), collectedInRange(query));
    }

    /** Balance of the whole filter, by bucket. */
    public AgingBalances calculateBalances(ReceivableQuery query) {
        var criteriaBuilder = entityManager.getCriteriaBuilder();
        var criteria = criteriaBuilder.createTupleQuery();
        var root = criteria.from(Invoice.class);
        criteria.select(criteriaBuilder.tuple(new ArrayList<>(balanceSums(query, root, criteriaBuilder))))
            .where(ReceivableSpecifications.matching(query).toPredicate(root, criteria, criteriaBuilder));
        return calculateBalances(entityManager.createQuery(criteria).getSingleResult(), 0);
    }

    /**
     * The same balances grouped by customer, from highest to lowest balance. It groups by id: if the name changed
     * between documents, it is still a single row.
     */
    public PageResult<CustomerAging> byCustomer(ReceivableQuery query) {
        var criteriaBuilder = entityManager.getCriteriaBuilder();
        var criteria = criteriaBuilder.createTupleQuery();
        var root = criteria.from(Invoice.class);
        Path<UUID> id = root.get("customerId");
        Path<BigDecimal> balance = root.get("balance");
        var selections = new ArrayList<Selection<?>>();
        selections.add(id);
        selections.add(criteriaBuilder.greatest(root.<String>get("customerName")));
        selections.addAll(balanceSums(query, root, criteriaBuilder));
        criteria.select(criteriaBuilder.tuple(selections))
            .where(ReceivableSpecifications.matching(query).toPredicate(root, criteria, criteriaBuilder))
            .groupBy(id)
            .orderBy(criteriaBuilder.desc(criteriaBuilder.sum(balance)), criteriaBuilder.asc(id));
        var items = entityManager.createQuery(criteria)
            .setFirstResult(query.page() * query.size()).setMaxResults(query.size())
            .getResultList().stream()
            .map(row -> new CustomerAging(row.get(0, UUID.class), row.get(1, String.class), calculateBalances(row, 2)))
            .toList();

        var counting = criteriaBuilder.createQuery(Long.class);
        var counted = counting.from(Invoice.class);
        counting.select(criteriaBuilder.countDistinct(counted.get("customerId")))
            .where(ReceivableSpecifications.matching(query).toPredicate(counted, counting, criteriaBuilder));
        long total = entityManager.createQuery(counting).getSingleResult();
        return new PageResult<>(items, query.page(), query.size(), total, (int) Math.ceilDiv(total, query.size()));
    }

    /** Total balance and one per bucket, in the order of {@link ReceivableAging}. */
    private static List<Expression<BigDecimal>> balanceSums(ReceivableQuery query, Root<Invoice> root,
            CriteriaBuilder criteriaBuilder) {
        Path<BigDecimal> balance = root.get("balance");
        Path<LocalDate> dueDate = root.get("dueDate");
        var sums = new ArrayList<Expression<BigDecimal>>();
        sums.add(criteriaBuilder.sum(balance));
        for (var aging : ReceivableAging.values()) {
            sums.add(sumWhen(criteriaBuilder,
                ReceivableSpecifications.inAging(aging, dueDate, query.today(), criteriaBuilder), balance));
        }
        return sums;
    }

    /** Reads {@link #balanceSums} starting at column {@code first}. */
    private static AgingBalances calculateBalances(Tuple row, int first) {
        return new AgingBalances(toCents(row.get(first, BigDecimal.class)),
            toCents(row.get(first + 1, BigDecimal.class)),
            toCents(row.get(first + 2, BigDecimal.class)), toCents(row.get(first + 3, BigDecimal.class)),
            toCents(row.get(first + 4, BigDecimal.class)), toCents(row.get(first + 5, BigDecimal.class)));
    }

    /** Collections dated in [from, to] (no limit if missing) of the invoices in scope. */
    private BigDecimal collectedInRange(ReceivableQuery query) {
        var criteriaBuilder = entityManager.getCriteriaBuilder();
        var criteria = criteriaBuilder.createQuery(BigDecimal.class);
        var payment = criteria.from(Payment.class);
        var invoices = criteria.subquery(UUID.class);
        var invoice = invoices.from(Invoice.class);
        invoices.select(invoice.get("id"))
            .where(ReceivableSpecifications.matchingScope(query).toPredicate(invoice, criteria, criteriaBuilder));
        var predicates = new ArrayList<Predicate>();
        predicates.add(criteriaBuilder.equal(payment.get("companyId"), query.companyId()));
        predicates.add(payment.get("invoiceId").in(invoices));
        Path<LocalDate> date = payment.get("paymentDate");
        if (query.from() != null) predicates.add(criteriaBuilder.greaterThanOrEqualTo(date, query.from()));
        if (query.to() != null) predicates.add(criteriaBuilder.lessThanOrEqualTo(date, query.to()));
        criteria.select(criteriaBuilder.sum(payment.<BigDecimal>get("amount")))
            .where(predicates.toArray(Predicate[]::new));
        return toCents(entityManager.createQuery(criteria).getSingleResult());
    }

    private static Expression<BigDecimal> sumWhen(CriteriaBuilder criteriaBuilder, Predicate condition,
        Path<BigDecimal> value) {
        return criteriaBuilder.sum(criteriaBuilder.<BigDecimal>selectCase().when(condition, value)
            .otherwise(BigDecimal.ZERO));
    }

    private static BigDecimal toCents(BigDecimal value) {
        return InvoiceCalculator.roundToCents(value == null ? BigDecimal.ZERO : value);
    }
}
