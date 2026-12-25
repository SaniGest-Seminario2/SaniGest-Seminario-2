package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.MovementQuery;
import com.sanigest.billing.dtos.MovementSummary;
import com.sanigest.billing.dtos.MovementSummary.CategoryTotal;
import com.sanigest.billing.dtos.MovementSummary.DayFlow;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.billing.policy.InvoiceCalculator;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Root;

import java.math.BigDecimal;
import java.text.Collator;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Repository;

/**
 * Resumen de ingresos y egresos en tres consultas: flujo por día (los totales son su suma), egresos por categoría y
 * opciones del filtro Categoría. Las transferencias internas y lo
 * anulado no suman.
 */
@Repository
public class MovementSummaryQuery {

    private final EntityManager entityManager;

    public MovementSummaryQuery(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public MovementSummary summary(MovementQuery query) {
        var byDay = byDay(query);
        return new MovementSummary(
            byDay.stream().map(DayFlow::income).reduce(money(null), BigDecimal::add),
            byDay.stream().map(DayFlow::expense).reduce(money(null), BigDecimal::add),
            byDay, expensesByCategory(query), categories(query.withoutCategory()));
    }

    private List<DayFlow> byDay(MovementQuery query) {
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createTupleQuery();
        var root = criteria.from(Movement.class);
        Expression<LocalDate> day = root.get("date");
        criteria.multiselect(day, sumOf(MovementType.INCOME, root, cb), sumOf(MovementType.EXPENSE, root, cb))
            .where(MovementSpecifications.matching(query).toPredicate(root, criteria, cb),
                cb.notEqual(root.get("type"), MovementType.INTERNAL_TRANSFER), cb.isNull(root.get("voidedAt")))
            .groupBy(day).orderBy(cb.asc(day));
        return entityManager.createQuery(criteria).getResultList().stream()
            .map(row -> new DayFlow(row.get(0, LocalDate.class), money(row.get(1, BigDecimal.class)),
                money(row.get(2, BigDecimal.class))))
            .toList();
    }

    private List<CategoryTotal> expensesByCategory(MovementQuery query) {
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createTupleQuery();
        var root = criteria.from(Movement.class);
        Expression<String> category = root.get("category");
        Expression<BigDecimal> total = cb.sum(root.<BigDecimal>get("amount"));
        criteria.multiselect(category, total)
            .where(MovementSpecifications.matching(query).toPredicate(root, criteria, cb),
                cb.equal(root.get("type"), MovementType.EXPENSE), cb.isNull(root.get("voidedAt")))
            .groupBy(category).orderBy(cb.desc(total), cb.asc(category));
        return entityManager.createQuery(criteria).getResultList().stream()
            .map(row -> new CategoryTotal(row.get(0, String.class), money(row.get(1, BigDecimal.class))))
            .toList();
    }

    private List<String> categories(MovementQuery query) {
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createQuery(String.class);
        var root = criteria.from(Movement.class);
        criteria.select(root.get("category")).distinct(true)
            .where(MovementSpecifications.matching(query).toPredicate(root, criteria, cb),
                cb.isNotNull(root.get("category")));
        // Orden alfabético en español, sin depender de la intercalación de la base.
        return entityManager.createQuery(criteria).getResultList().stream()
            .sorted(Collator.getInstance(Locale.of("es", "DO"))).toList();
    }

    private static Expression<BigDecimal> sumOf(MovementType type, Root<Movement> root, CriteriaBuilder cb) {
        return cb.sum(cb.<BigDecimal>selectCase().when(cb.equal(root.get("type"), type), root.<BigDecimal>get("amount"))
            .otherwise(BigDecimal.ZERO));
    }

    private static BigDecimal money(BigDecimal value) {
        return InvoiceCalculator.round2(value == null ? BigDecimal.ZERO : value);
    }
}
