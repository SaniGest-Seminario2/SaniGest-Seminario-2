package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.PurchaseQuery;
import com.sanigest.purchasing.dtos.PurchaseTotals;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.PurchaseStatus;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.policy.PurchaseCalculator;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Root;

import java.math.BigDecimal;
import java.util.EnumMap;

/** Implementación del fragmento: {@code SELECT type, SUM(total neto), SUM(balance) ... GROUP BY type}. */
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
        criteria.select(cb.tuple(root.get("type"), cb.sum(netTotal(root, cb)),
                cb.sum(root.<BigDecimal>get("balance"))))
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

    /** {@code total + debited − credited}: las notas de proveedores cambian lo que costó el registro. */
    private static Expression<BigDecimal> netTotal(Root<Purchase> root, CriteriaBuilder cb) {
        var debited = cb.coalesce(root.<BigDecimal>get("debited"), BigDecimal.ZERO);
        var credited = cb.coalesce(root.<BigDecimal>get("credited"), BigDecimal.ZERO);
        return cb.diff(cb.sum(root.<BigDecimal>get("total"), debited), credited);
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static BigDecimal money(BigDecimal value) {
        return PurchaseCalculator.round2(orZero(value));
    }
}
