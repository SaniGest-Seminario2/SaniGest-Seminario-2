package com.sanigest.purchasing.repository.custom;

import com.sanigest.purchasing.dtos.query.PurchaseQuery;
import com.sanigest.purchasing.dtos.summary.PurchaseTotals;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.utils.calculator.PurchaseCalculator;
import com.sanigest.purchasing.utils.specification.PurchaseSpecifications;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Root;

import java.math.BigDecimal;
import java.util.EnumMap;

/** Implementation of the fragment: {@code SELECT type, SUM(net total), SUM(balance) ... GROUP BY type}. */
class PurchaseTotalsRepositoryImpl implements PurchaseTotalsRepository {

    private final EntityManager entityManager;

    PurchaseTotalsRepositoryImpl(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public PurchaseTotals calculateTotals(PurchaseQuery query) {
        var criteriaBuilder = entityManager.getCriteriaBuilder();
        var criteria = criteriaBuilder.createTupleQuery();
        var root = criteria.from(Purchase.class);
        var predicate = criteriaBuilder.and(
            PurchaseSpecifications.matching(query).toPredicate(root, criteria, criteriaBuilder),
            criteriaBuilder.equal(root.get("status"), PurchaseStatus.REGISTERED));
        criteria.select(criteriaBuilder.tuple(root.get("type"), criteriaBuilder.sum(netTotal(root, criteriaBuilder)),
                criteriaBuilder.sum(root.<BigDecimal>get("balance"))))
            .where(predicate)
            .groupBy(root.get("type"));

        var totalByType = new EnumMap<PurchaseType, BigDecimal>(PurchaseType.class);
        BigDecimal outstanding = BigDecimal.ZERO;
        for (Tuple row : entityManager.createQuery(criteria).getResultList()) {
            totalByType.put(row.get(0, PurchaseType.class), orZero(row.get(1, BigDecimal.class)));
            outstanding = outstanding.add(orZero(row.get(2, BigDecimal.class)));
        }
        BigDecimal total = totalByType.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        return new PurchaseTotals(
            toCents(totalByType.get(PurchaseType.PURCHASE)),
            toCents(totalByType.get(PurchaseType.EXPENSE)),
            toCents(totalByType.get(PurchaseType.ASSET)),
            toCents(outstanding),
            toCents(total.subtract(outstanding)),
            toCents(total));
    }

    /** {@code total + debited − credited}: the supplier notes change what the document cost. */
    private static Expression<BigDecimal> netTotal(Root<Purchase> root, CriteriaBuilder criteriaBuilder) {
        var debited = criteriaBuilder.coalesce(root.<BigDecimal>get("debited"), BigDecimal.ZERO);
        var credited = criteriaBuilder.coalesce(root.<BigDecimal>get("credited"), BigDecimal.ZERO);
        return criteriaBuilder.diff(criteriaBuilder.sum(root.<BigDecimal>get("total"), debited), credited);
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static BigDecimal toCents(BigDecimal value) {
        return PurchaseCalculator.roundToCents(orZero(value));
    }
}
