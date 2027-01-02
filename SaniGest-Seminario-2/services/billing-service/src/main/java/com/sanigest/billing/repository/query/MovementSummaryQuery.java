package com.sanigest.billing.repository.query;

import com.sanigest.billing.dtos.query.MovementQuery;
import com.sanigest.billing.dtos.report.CashFlow;
import com.sanigest.billing.dtos.summary.MovementSummary;
import com.sanigest.billing.dtos.summary.MovementSummary.CategoryTotal;
import com.sanigest.billing.dtos.summary.MovementSummary.DayFlow;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.billing.enums.category.MovementOrigin;
import com.sanigest.billing.enums.type.MovementType;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;
import com.sanigest.billing.utils.specification.MovementSpecifications;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Root;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Repository;

/**
 * Income and expense summary in three queries: flow per day (the totals are its sum), expenses by category and
 * options of the category filter. Internal transfers and what is
 * voided do not add up.
 */
@Repository
public class MovementSummaryQuery {

    private final EntityManager entityManager;

    public MovementSummaryQuery(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public MovementSummary calculateSummary(MovementQuery query) {
        var byDay = byDay(query);
        return new MovementSummary(
            byDay.stream().map(DayFlow::income).reduce(toCents(null), BigDecimal::add),
            byDay.stream().map(DayFlow::expense).reduce(toCents(null), BigDecimal::add),
            byDay, expensesByCategory(query), findCategories(query.withoutCategory()));
    }

    /** The same money in and out as {@link #summary}, by category and section, in the order in which they are presented. */
    public List<CashFlow.Line> cashFlow(long companyId, LocalDate from, LocalDate to) {
        var query = new MovementQuery(companyId, 0, 1, "", from, to, null, null, null, null);
        var criteriaBuilder = entityManager.getCriteriaBuilder();
        var criteria = criteriaBuilder.createTupleQuery();
        var root = criteria.from(Movement.class);
        Expression<MovementType> type = root.get("type");
        Expression<MovementCategory> category = root.get("category");
        Expression<Boolean> manual = criteriaBuilder.<Boolean>selectCase()
            .when(criteriaBuilder.equal(root.get("origin"), MovementOrigin.MANUAL), true).otherwise(false);
        criteria.select(criteriaBuilder.tuple(type, category, manual,
            criteriaBuilder.sum(root.<BigDecimal>get("amount"))))
            .where(MovementSpecifications.matching(query).toPredicate(root, criteria, criteriaBuilder),
                criteriaBuilder.notEqual(type, MovementType.INTERNAL_TRANSFER),
                criteriaBuilder.isNull(root.get("voidedAt")))
            .groupBy(type, category, manual);
        return entityManager.createQuery(criteria).getResultList().stream()
            .map(row -> new CashFlow.Line(row.get(1, MovementCategory.class).activity(),
                row.get(0, MovementType.class), row.get(1, MovementCategory.class),
                toCents(row.get(3, BigDecimal.class)),
                row.get(2, Boolean.class)))
            .sorted(Comparator.comparing(CashFlow.Line::activity).thenComparing(CashFlow.Line::type)
                .thenComparing(CashFlow.Line::total, Comparator.reverseOrder())
                .thenComparing(CashFlow.Line::category))
            .toList();
    }

    private List<DayFlow> byDay(MovementQuery query) {
        var criteriaBuilder = entityManager.getCriteriaBuilder();
        var criteria = criteriaBuilder.createTupleQuery();
        var root = criteria.from(Movement.class);
        Expression<LocalDate> day = root.get("date");
        criteria.select(criteriaBuilder.tuple(day, sumOf(MovementType.INCOME, root, criteriaBuilder),
            sumOf(MovementType.EXPENSE, root, criteriaBuilder)))
            .where(MovementSpecifications.matching(query).toPredicate(root, criteria, criteriaBuilder),
                criteriaBuilder.notEqual(root.get("type"), MovementType.INTERNAL_TRANSFER),
                criteriaBuilder.isNull(root.get("voidedAt")))
            .groupBy(day).orderBy(criteriaBuilder.asc(day));
        return entityManager.createQuery(criteria).getResultList().stream()
            .map(row -> new DayFlow(row.get(0, LocalDate.class), toCents(row.get(1, BigDecimal.class)),
                toCents(row.get(2, BigDecimal.class))))
            .toList();
    }

    private List<CategoryTotal> expensesByCategory(MovementQuery query) {
        var criteriaBuilder = entityManager.getCriteriaBuilder();
        var criteria = criteriaBuilder.createTupleQuery();
        var root = criteria.from(Movement.class);
        Expression<MovementCategory> category = root.get("category");
        Expression<BigDecimal> total = criteriaBuilder.sum(root.<BigDecimal>get("amount"));
        criteria.select(criteriaBuilder.tuple(category, total))
            .where(MovementSpecifications.matching(query).toPredicate(root, criteria, criteriaBuilder),
                criteriaBuilder.equal(root.get("type"), MovementType.EXPENSE),
                criteriaBuilder.isNull(root.get("voidedAt")))
            .groupBy(category).orderBy(criteriaBuilder.desc(total), criteriaBuilder.asc(category));
        return entityManager.createQuery(criteria).getResultList().stream()
            .map(row -> new CategoryTotal(row.get(0, MovementCategory.class), toCents(row.get(1, BigDecimal.class))))
            .toList();
    }

    private List<MovementCategory> findCategories(MovementQuery query) {
        var criteriaBuilder = entityManager.getCriteriaBuilder();
        var criteria = criteriaBuilder.createQuery(MovementCategory.class);
        var root = criteria.from(Movement.class);
        criteria.select(root.get("category")).distinct(true)
            .where(MovementSpecifications.matching(query).toPredicate(root, criteria, criteriaBuilder),
                criteriaBuilder.isNotNull(root.get("category")));
        return entityManager.createQuery(criteria).getResultList().stream().sorted().toList();
    }

    private static Expression<BigDecimal> sumOf(MovementType type, Root<Movement> root,
        CriteriaBuilder criteriaBuilder) {
        return criteriaBuilder.sum(criteriaBuilder.<BigDecimal>selectCase()
            .when(criteriaBuilder.equal(root.get("type"), type), root.<BigDecimal>get("amount"))
            .otherwise(BigDecimal.ZERO));
    }

    private static BigDecimal toCents(BigDecimal value) {
        return InvoiceCalculator.roundToCents(value == null ? BigDecimal.ZERO : value);
    }
}
