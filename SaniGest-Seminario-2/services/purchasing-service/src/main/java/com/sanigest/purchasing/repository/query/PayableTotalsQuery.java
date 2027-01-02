package com.sanigest.purchasing.repository.query;

import com.sanigest.paging.PageResult;
import com.sanigest.purchasing.dtos.query.PayableQuery;
import com.sanigest.purchasing.dtos.summary.AgingBalances;
import com.sanigest.purchasing.dtos.summary.PayableTotals;
import com.sanigest.purchasing.dtos.summary.SupplierAging;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierPayment;
import com.sanigest.purchasing.enums.filter.PayableAging;
import com.sanigest.purchasing.utils.calculator.PurchaseCalculator;
import com.sanigest.purchasing.utils.specification.PayableSpecifications;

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

    public PayableTotals calculateTotals(PayableQuery query) {
        var agingBalances = calculateBalances(query);
        return new PayableTotals(agingBalances.outstanding(), agingBalances.overdue(), agingBalances.current(),
            agingBalances.d1To30(), agingBalances.d31To60(), agingBalances.d61To90(),
            agingBalances.d90Plus(), paidInRange(query));
    }

    /** Balance of the whole filter, by bucket. */
    public AgingBalances calculateBalances(PayableQuery query) {
        var criteriaBuilder = entityManager.getCriteriaBuilder();
        var criteria = criteriaBuilder.createTupleQuery();
        var root = criteria.from(Purchase.class);
        criteria.select(criteriaBuilder.tuple(new ArrayList<>(balanceSums(query, root, criteriaBuilder))))
            .where(PayableSpecifications.matching(query).toPredicate(root, criteria, criteriaBuilder));
        return calculateBalances(entityManager.createQuery(criteria).getSingleResult(), 0);
    }

    /**
     * The same balances grouped by supplier, from highest to lowest balance. They are grouped by id: if the name
     * changed between documents, it is still a single row.
     */
    public PageResult<SupplierAging> bySupplier(PayableQuery query) {
        var criteriaBuilder = entityManager.getCriteriaBuilder();
        var criteria = criteriaBuilder.createTupleQuery();
        var root = criteria.from(Purchase.class);
        Path<UUID> id = root.get("supplierId");
        Path<BigDecimal> balance = root.get("balance");
        var selections = new ArrayList<Selection<?>>();
        selections.add(id);
        selections.add(criteriaBuilder.greatest(root.<String>get("supplierName")));
        selections.addAll(balanceSums(query, root, criteriaBuilder));
        criteria.select(criteriaBuilder.tuple(selections))
            .where(PayableSpecifications.matching(query).toPredicate(root, criteria, criteriaBuilder))
            .groupBy(id)
            .orderBy(criteriaBuilder.desc(criteriaBuilder.sum(balance)), criteriaBuilder.asc(id));
        var items = entityManager.createQuery(criteria)
            .setFirstResult(query.page() * query.size()).setMaxResults(query.size())
            .getResultList().stream()
            .map(row -> new SupplierAging(row.get(0, UUID.class), row.get(1, String.class), calculateBalances(row, 2)))
            .toList();

        var counting = criteriaBuilder.createQuery(Long.class);
        var counted = counting.from(Purchase.class);
        counting.select(criteriaBuilder.countDistinct(counted.get("supplierId")))
            .where(PayableSpecifications.matching(query).toPredicate(counted, counting, criteriaBuilder));
        long total = entityManager.createQuery(counting).getSingleResult();
        return new PageResult<>(items, query.page(), query.size(), total, (int) Math.ceilDiv(total, query.size()));
    }

    /** Total balance and one per bucket, in the order of {@link PayableAging}. */
    private static List<Expression<BigDecimal>> balanceSums(PayableQuery query, Root<Purchase> root,
            CriteriaBuilder criteriaBuilder) {
        Path<BigDecimal> balance = root.get("balance");
        Path<LocalDate> dueDate = root.get("dueDate");
        var sums = new ArrayList<Expression<BigDecimal>>();
        sums.add(criteriaBuilder.sum(balance));
        for (var aging : PayableAging.values()) {
            sums.add(sumWhen(criteriaBuilder,
                PayableSpecifications.inAging(aging, dueDate, query.today(), criteriaBuilder), balance));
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

    /** Payments dated in [from, to] (without a limit if they are missing) of the records in scope. */
    private BigDecimal paidInRange(PayableQuery query) {
        var criteriaBuilder = entityManager.getCriteriaBuilder();
        var criteria = criteriaBuilder.createQuery(BigDecimal.class);
        var payment = criteria.from(SupplierPayment.class);
        var purchases = criteria.subquery(UUID.class);
        var purchase = purchases.from(Purchase.class);
        purchases.select(purchase.get("id"))
            .where(PayableSpecifications.matchingScope(query).toPredicate(purchase, criteria, criteriaBuilder));
        var predicates = new ArrayList<Predicate>();
        predicates.add(criteriaBuilder.equal(payment.get("companyId"), query.companyId()));
        predicates.add(payment.get("purchaseId").in(purchases));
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
        return PurchaseCalculator.roundToCents(value == null ? BigDecimal.ZERO : value);
    }
}
