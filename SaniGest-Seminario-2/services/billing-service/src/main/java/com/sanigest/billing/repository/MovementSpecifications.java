package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.MovementQuery;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.utils.SearchText;

import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;

import java.time.LocalDate;
import java.util.ArrayList;

import org.springframework.data.jpa.domain.Specification;

/**
 * Filtros de ingresos y egresos: siempre por {@code companyId}. PostgreSQL los aplica dentro de cada rama de la unión
 * de {@link Movement}, donde usan los índices {@code (company_id, fecha)}.
 */
public final class MovementSpecifications {

    private MovementSpecifications() {}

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
            String text = SearchText.key(query.text());
            if (!text.isEmpty()) {
                predicates.add(cb.like(root.get("searchText"), "%" + InvoiceSpecifications.escape(text) + "%", '\\'));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
