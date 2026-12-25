package com.sanigest.customer.repository;

import com.sanigest.customer.dtos.CustomerQuery;
import com.sanigest.customer.entity.Customer;

import jakarta.persistence.criteria.Predicate;

import java.util.ArrayList;
import java.util.Locale;

import org.springframework.data.jpa.domain.Specification;

/**
 * Filtros del listado. Siempre por {@code companyId}. El texto busca sin mayúsculas en nombre, correo y teléfono; si
 * solo tiene dígitos (ignorando guiones y espacios), también en el documento. Los comodines {@code %} y {@code _} del
 * usuario se escapan.
 */
public final class CustomerSpecifications {

    private static final char ESCAPE = '\\';

    private CustomerSpecifications() {}

    public static Specification<Customer> matching(CustomerQuery query) {
        return (root, criteria, cb) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.equal(root.get("companyId"), query.companyId()));
            if (query.status() != null) {
                predicates.add(cb.equal(root.get("status"), query.status()));
            }
            String text = query.text().toLowerCase(Locale.ROOT);
            if (!text.isEmpty()) {
                String like = "%" + escape(text) + "%";
                var any = new ArrayList<Predicate>();
                any.add(cb.like(cb.lower(root.get("fullName")), like, ESCAPE));
                any.add(cb.like(cb.lower(root.get("email")), like, ESCAPE));
                any.add(cb.like(root.get("primaryPhone"), like, ESCAPE));
                String digits = text.replaceAll("[\\s-]", "");
                if (!digits.isEmpty() && digits.chars().allMatch(Character::isDigit)) {
                    any.add(cb.like(root.get("taxId"), "%" + digits + "%"));
                    any.add(cb.like(root.get("primaryPhone"), "%" + digits + "%"));
                }
                predicates.add(cb.or(any.toArray(Predicate[]::new)));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    static String escape(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
