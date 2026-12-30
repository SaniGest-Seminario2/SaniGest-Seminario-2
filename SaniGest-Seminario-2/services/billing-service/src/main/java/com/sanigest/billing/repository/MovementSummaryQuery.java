package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.CashFlow;
import com.sanigest.billing.dtos.MovementQuery;
import com.sanigest.billing.dtos.MovementSummary;
import com.sanigest.billing.dtos.MovementSummary.CategoryTotal;
import com.sanigest.billing.dtos.MovementSummary.DayFlow;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.enums.MovementOrigin;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.billing.policy.CashFlowPolicy;
import com.sanigest.billing.policy.InvoiceCalculator;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Root;

import java.math.BigDecimal;
import java.text.Collator;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Repository;

/**
 * Income and expense summary in three queries: flow per day (the totals are its sum), expenses by category and
 * options of the Categoría filter. Internal transfers and what is
 * voided do not add up.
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

    /** The same money in and out as {@link #summary}, by category and section, in the order in which they are presented. */
    public List<CashFlow.Line> cashFlow(long companyId, LocalDate from, LocalDate to) {
        var query = new MovementQuery(companyId, 0, 1, "", from, to, null, null, null, null);
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createTupleQuery();
        var root = criteria.from(Movement.class);
        Expression<MovementType> type = root.get("type");
        Expression<String> category = root.get("category");
        Expression<Boolean> manual = cb.<Boolean>selectCase()
            .when(cb.equal(root.get("origin"), MovementOrigin.MANUAL), true).otherwise(false);
        criteria.select(cb.tuple(type, category, manual, cb.sum(root.<BigDecimal>get("amount"))))
            .where(MovementSpecifications.matching(query).toPredicate(root, criteria, cb),
                cb.notEqual(type, MovementType.INTERNAL_TRANSFER), cb.isNull(root.get("voidedAt")))
            .groupBy(type, category, manual);
        return entityManager.createQuery(criteria).getResultList().stream()
            .map(row -> new CashFlow.Line(CashFlowPolicy.activity(row.get(1, String.class)),
                row.get(0, MovementType.class), row.get(1, String.class), money(row.get(3, BigDecimal.class)),
                row.get(2, Boolean.class)))
            .sorted(Comparator.comparing(CashFlow.Line::activity).thenComparing(CashFlow.Line::type)
                .thenComparing(CashFlow.Line::total, Comparator.reverseOrder())
                .thenComparing(CashFlow.Line::category))
            .toList();
    }

    private List<DayFlow> byDay(MovementQuery query) {
        var cb = entityManager.getCriteriaBuilder();
        var criteria = cb.createTupleQuery();
        var root = criteria.from(Movement.class);
        Expression<LocalDate> day = root.get("date");
        criteria.select(cb.tuple(day, sumOf(MovementType.INCOME, root, cb), sumOf(MovementType.EXPENSE, root, cb)))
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
        criteria.select(cb.tuple(category, total))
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
        // Spanish alphabetical order, without depending on the database's collation.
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
