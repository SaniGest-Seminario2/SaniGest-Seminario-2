package com.sanigest.billing.utils.specification;

import com.sanigest.billing.dtos.query.MovementQuery;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.utils.text.MovementTexts;

import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;

import java.time.LocalDate;
import java.util.ArrayList;

import org.springframework.data.jpa.domain.Specification;

/**
 * Income and expense filters: always by {@code companyId}. PostgreSQL applies them inside each branch of the
 * {@link Movement} union, where they use the {@code (company_id, fecha)} indexes.
 */
public final class MovementSpecifications {

    private MovementSpecifications() {}

    /** Pattern for {@code LIKE} of what contains the text. */
    public static String likePattern(String text) {
        return "%" + InvoiceSpecifications.escape(text) + "%";
    }

    public static Specification<Movement> matching(MovementQuery query) {
        return (root, criteria, criteriaBuilder) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(criteriaBuilder.equal(root.get("companyId"), query.companyId()));
            Path<LocalDate> date = root.get("date");
            if (query.from() != null) predicates.add(criteriaBuilder.greaterThanOrEqualTo(date, query.from()));
            if (query.to() != null) predicates.add(criteriaBuilder.lessThanOrEqualTo(date, query.to()));
            if (query.type() != null) predicates.add(criteriaBuilder.equal(root.get("type"), query.type()));
            if (query.origin() != null) predicates.add(criteriaBuilder.equal(root.get("origin"), query.origin()));
            if (query.method() != null) predicates.add(criteriaBuilder.equal(root.get("method"), query.method()));
            if (query.category() != null) predicates.add(criteriaBuilder.equal(root.get("category"), query.category()));
            var search = MovementTexts.search(query.text());
            if (!search.key().isEmpty()) {
                predicates.add(criteriaBuilder.or(criteriaBuilder.like(root.get("searchText"),
                    likePattern(search.key()), '\\'),
                    root.get("category").in(search.categories()), root.get("conceptCode").in(search.concepts()),
                    criteriaBuilder.and(root.get("conceptCode").in(search.numbered()),
                        criteriaBuilder.like(criteriaBuilder.lower(root.get("sourceNumber")),
                            likePattern(search.number()), '\\'))));
            }
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }
}
