package com.sanigest.customer.utils.specification;

import com.sanigest.customer.dtos.query.CustomerQuery;
import com.sanigest.customer.entity.Customer;

import jakarta.persistence.criteria.Predicate;

import java.util.ArrayList;
import java.util.Locale;

import org.springframework.data.jpa.domain.Specification;

/**
 * List filters. Always by {@code companyId}. The text searches name, email and phone number ignoring case; if it only
 * has digits (ignoring hyphens and spaces), the document too. The user's {@code %} and {@code _} wildcards are
 * escaped.
 */
public final class CustomerSpecifications {

    private static final char ESCAPE = '\\';

    private CustomerSpecifications() {}

    public static Specification<Customer> matching(CustomerQuery query) {
        return (root, criteria, criteriaBuilder) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(criteriaBuilder.equal(root.get("companyId"), query.companyId()));
            if (query.status() != null) {
                predicates.add(criteriaBuilder.equal(root.get("status"), query.status()));
            }
            String text = query.text().toLowerCase(Locale.ROOT);
            if (!text.isEmpty()) {
                String like = "%" + escape(text) + "%";
                var any = new ArrayList<Predicate>();
                any.add(criteriaBuilder.like(criteriaBuilder.lower(root.get("fullName")), like, ESCAPE));
                any.add(criteriaBuilder.like(criteriaBuilder.lower(root.get("email")), like, ESCAPE));
                any.add(criteriaBuilder.like(root.get("primaryPhone"), like, ESCAPE));
                String digits = text.replaceAll("[\\s-]", "");
                if (!digits.isEmpty() && digits.chars().allMatch(Character::isDigit)) {
                    any.add(criteriaBuilder.like(root.get("taxId"), "%" + digits + "%"));
                    any.add(criteriaBuilder.like(root.get("primaryPhone"), "%" + digits + "%"));
                }
                predicates.add(criteriaBuilder.or(any.toArray(Predicate[]::new)));
            }
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }

    static String escape(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
