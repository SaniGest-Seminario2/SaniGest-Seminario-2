package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.PurchaseQuery;
import com.sanigest.purchasing.dtos.PurchaseTotals;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.PurchaseStatus;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.policy.PurchaseCalculator;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;

import java.math.BigDecimal;
import java.util.EnumMap;

/** Implementación del fragmento: {@code SELECT type, SUM(total), SUM(balance) ... GROUP BY type}. */
class PurchaseTotalsRepositoryImpl implements PurchaseTotalsRepository {

    private final EntityManager entityManager;

    PurchaseTotalsRepositoryImpl(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public PurchaseTotals totals(PurchaseQuery query) {
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createTupleQuery();
        var root = criteria.from(Purchase.class);
        var predicate = cb.and(
            PurchaseSpecifications.matching(query).toPredicate(root, criteria, cb),
            cb.equal(root.get("status"), PurchaseStatus.REGISTERED));
        criteria.multiselect(root.get("type"), cb.sum(root.<BigDecimal>get("total")),
                cb.sum(root.<BigDecimal>get("balance")))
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
            money(totalByType.get(PurchaseType.PURCHASE)),
            money(totalByType.get(PurchaseType.EXPENSE)),
            money(totalByType.get(PurchaseType.ASSET)),
            money(outstanding),
            money(total.subtract(outstanding)),
            money(total));
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static BigDecimal money(BigDecimal value) {
        return PurchaseCalculator.round2(orZero(value));
    }
}
