package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.AgingBalances;
import com.sanigest.purchasing.dtos.PageResult;
import com.sanigest.purchasing.dtos.PayableQuery;
import com.sanigest.purchasing.dtos.PayableTotals;
import com.sanigest.purchasing.dtos.SupplierAging;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierPayment;
import com.sanigest.purchasing.enums.PayableAging;
import com.sanigest.purchasing.policy.PurchaseCalculator;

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
 * Totals of the accounts payable list: the balances by bucket in a single query
 * ({@code SUM(CASE WHEN ... THEN balance ELSE 0 END)}) and "Pagado en el período" in another one, over
 * the payments.
 */
@Repository
public class PayableTotalsQuery {

    private final EntityManager entityManager;

    public PayableTotalsQuery(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public PayableTotals totals(PayableQuery query) {
        var b = balances(query);
        return new PayableTotals(b.outstanding(), b.overdue(), b.current(), b.d1To30(), b.d31To60(), b.d61To90(),
            b.d90Plus(), paidInRange(query));
    }

    /** Balance of the whole filter, by bucket. */
    public AgingBalances balances(PayableQuery query) {
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createTupleQuery();
        var root = criteria.from(Purchase.class);
        criteria.select(cb.tuple(new ArrayList<>(balanceSums(query, root, cb))))
            .where(PayableSpecifications.matching(query).toPredicate(root, criteria, cb));
        return balances(entityManager.createQuery(criteria).getSingleResult(), 0);
    }

    /**
     * The same balances grouped by supplier, from highest to lowest balance. They are grouped by id: if the name
     * changed between documents, it is still a single row.
     */
    public PageResult<SupplierAging> bySupplier(PayableQuery query) {
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createTupleQuery();
        var root = criteria.from(Purchase.class);
        Path<UUID> id = root.get("supplierId");
        Path<BigDecimal> balance = root.get("balance");
        var selections = new ArrayList<Selection<?>>();
        selections.add(id);
        selections.add(cb.greatest(root.<String>get("supplierName")));
        selections.addAll(balanceSums(query, root, cb));
        criteria.select(cb.tuple(selections))
            .where(PayableSpecifications.matching(query).toPredicate(root, criteria, cb))
            .groupBy(id)
            .orderBy(cb.desc(cb.sum(balance)), cb.asc(id));
        var items = entityManager.createQuery(criteria)
            .setFirstResult(query.page() * query.size()).setMaxResults(query.size())
            .getResultList().stream()
            .map(row -> new SupplierAging(row.get(0, UUID.class), row.get(1, String.class), balances(row, 2)))
            .toList();

        var counting = cb.createQuery(Long.class);
        var counted = counting.from(Purchase.class);
        counting.select(cb.countDistinct(counted.get("supplierId")))
            .where(PayableSpecifications.matching(query).toPredicate(counted, counting, cb));
        long total = entityManager.createQuery(counting).getSingleResult();
        return new PageResult<>(items, query.page(), query.size(), total, (int) Math.ceilDiv(total, query.size()));
    }

    /** Total balance and one per bucket, in the order of {@link PayableAging}. */
    private static List<Expression<BigDecimal>> balanceSums(PayableQuery query, Root<Purchase> root,
            CriteriaBuilder cb) {
        Path<BigDecimal> balance = root.get("balance");
        Path<LocalDate> dueDate = root.get("dueDate");
        var sums = new ArrayList<Expression<BigDecimal>>();
        sums.add(cb.sum(balance));
        for (var aging : PayableAging.values()) {
            sums.add(sumWhen(cb, PayableSpecifications.inAging(aging, dueDate, query.today(), cb), balance));
        }
        return sums;
    }

    /** Reads {@link #balanceSums} starting at column {@code first}. */
    private static AgingBalances balances(Tuple row, int first) {
        return new AgingBalances(money(row.get(first, BigDecimal.class)), money(row.get(first + 1, BigDecimal.class)),
            money(row.get(first + 2, BigDecimal.class)), money(row.get(first + 3, BigDecimal.class)),
            money(row.get(first + 4, BigDecimal.class)), money(row.get(first + 5, BigDecimal.class)));
    }

    /** Payments dated in [from, to] (without a limit if they are missing) of the records in scope. */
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
