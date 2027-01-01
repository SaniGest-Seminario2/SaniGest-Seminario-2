package com.sanigest.billing.utils.specification;

import com.sanigest.billing.dtos.query.CashSessionQuery;
import com.sanigest.billing.entity.CashSession;
import com.sanigest.billing.utils.time.BusinessCalendar;

import jakarta.persistence.criteria.Predicate;

import java.time.ZoneId;
import java.util.ArrayList;

import org.springframework.data.jpa.domain.Specification;

/** Cash shift filters. Always by {@code companyId}: authorizing does not replace the company filter. */
public final class CashSessionSpecifications {

    private static final ZoneId ZONE = ZoneId.of(BusinessCalendar.ZONE);

    private CashSessionSpecifications() {}

    /** The dates are those of the opening, both included. */
    public static Specification<CashSession> matching(CashSessionQuery query) {
        return (root, criteria, criteriaBuilder) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(criteriaBuilder.equal(root.get("companyId"), query.companyId()));
            if (query.status() != null) predicates.add(criteriaBuilder.equal(root.get("status"), query.status()));
            if (query.cashierId() != null) predicates.add(criteriaBuilder.equal(root.get("cashierId"),
                query.cashierId()));
            if (query.from() != null) {
                predicates.add(criteriaBuilder.greaterThanOrEqualTo(root.get("openedAt"),
                    query.from().atStartOfDay(ZONE).toInstant()));
            }
            if (query.to() != null) {
                predicates.add(criteriaBuilder.lessThan(root.get("openedAt"),
                    query.to().plusDays(1).atStartOfDay(ZONE).toInstant()));
            }
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }
}
