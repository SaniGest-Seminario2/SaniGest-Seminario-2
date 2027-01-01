package com.sanigest.purchasing.utils.specification;

import com.sanigest.purchasing.dtos.query.SupplierQuery;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.category.SupplierCategory;

import jakarta.persistence.criteria.Predicate;

import java.util.ArrayList;
import java.util.Locale;

import org.springframework.data.jpa.domain.Specification;

/**
 * Filters of the list. Always by {@code companyId}: authorizing does not replace the filter by company.
 * <p>
 * The text searches (case-insensitively) in name, contact person and phone number; in the document, without hyphens
 * or spaces (it is stored with digits only); and in the category by its name in Spanish. The user's {@code %} and
 * {@code _} wildcards are escaped: they look for the literal character.
 */
public final class SupplierSpecifications {

    private static final char ESCAPE = '\\';

    private SupplierSpecifications() {}

    public static Specification<Supplier> matching(SupplierQuery query) {
        return (root, criteria, criteriaBuilder) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(criteriaBuilder.equal(root.get("companyId"), query.companyId()));
            if (query.status() != null) {
                predicates.add(criteriaBuilder.equal(root.get("status"), query.status()));
            }
            String text = query.text().strip();
            if (!text.isEmpty()) {
                String like = "%" + escape(text.toLowerCase(Locale.ROOT)) + "%";
                var any = new ArrayList<Predicate>();
                any.add(criteriaBuilder.like(criteriaBuilder.lower(root.get("name")), like, ESCAPE));
                any.add(criteriaBuilder.like(criteriaBuilder.lower(root.get("contactName")), like, ESCAPE));
                any.add(criteriaBuilder.like(criteriaBuilder.lower(root.get("phone")), like, ESCAPE));
                String digits = text.replace("-", "").replace(" ", "");
                if (!digits.isEmpty() && digits.chars().allMatch(Character::isDigit)) {
                    any.add(criteriaBuilder.like(root.get("taxId"), "%" + digits + "%"));
                }
                var categories = SupplierCategory.matching(text);
                if (!categories.isEmpty()) {
                    any.add(root.get("category").in(categories));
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
