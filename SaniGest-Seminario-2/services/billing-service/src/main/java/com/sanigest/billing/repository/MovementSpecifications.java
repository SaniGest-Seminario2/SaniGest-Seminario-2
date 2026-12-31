package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.MovementQuery;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.policy.MovementTexts;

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
    public static String like(String text) {
        return "%" + InvoiceSpecifications.escape(text) + "%";
    }

    public static Specification<Movement> matching(MovementQuery query) {
        return (root, criteria, cb) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.equal(root.get("companyId"), query.companyId()));
            Path<LocalDate> date = root.get("date");
            if (query.from() != null) predicates.add(cb.greaterThanOrEqualTo(date, query.from()));
            if (query.to() != null) predicates.add(cb.lessThanOrEqualTo(date, query.to()));
            if (query.type() != null) predicates.add(cb.equal(root.get("type"), query.type()));
            if (query.origin() != null) predicates.add(cb.equal(root.get("origin"), query.origin()));
            if (query.method() != null) predicates.add(cb.equal(root.get("method"), query.method()));
            if (query.category() != null) predicates.add(cb.equal(root.get("category"), query.category()));
            var search = MovementTexts.search(query.text());
            if (!search.key().isEmpty()) {
                predicates.add(cb.or(cb.like(root.get("searchText"), like(search.key()), '\\'),
                    root.get("category").in(search.categories()), root.get("conceptCode").in(search.concepts()),
                    cb.and(root.get("conceptCode").in(search.numbered()),
                        cb.like(cb.lower(root.get("sourceNumber")), like(search.number()), '\\'))));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
