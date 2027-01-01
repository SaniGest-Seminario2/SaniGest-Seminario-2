package com.sanigest.purchasing.utils.specification;

import com.sanigest.purchasing.dtos.query.PurchaseQuery;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.status.PaymentStatus;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.utils.text.SearchText;

import jakarta.persistence.criteria.Predicate;

import java.util.ArrayList;

import org.springframework.data.jpa.domain.Specification;

/**
 * Filters of the list. Always by {@code companyId} and by the types the user can read: authorizing does not replace
 * the filter by company.
 * <p>
 * The text searches, ignoring accents and case, in {@code search_text} (number, concept, lines, supplier and invoice).
 * The user's {@code %} and {@code _} wildcards are escaped: they look for the literal character.
 */
public final class PurchaseSpecifications {

    private static final char ESCAPE = '\\';

    private PurchaseSpecifications() {}

    public static Specification<Purchase> matching(PurchaseQuery query) {
        return (root, criteria, criteriaBuilder) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(criteriaBuilder.equal(root.get("companyId"), query.companyId()));
            predicates.add(criteriaBuilder.notEqual(root.get("status"), PurchaseStatus.OPENING_BALANCE));
            predicates.add(root.get("type").in(query.visibleTypes()));
            if (query.type() != null) {
                predicates.add(criteriaBuilder.equal(root.get("type"), query.type()));
            }
            if (query.status() != null) {
                predicates.add(switch (query.status()) {
                    case DRAFT -> criteriaBuilder.equal(root.get("status"), PurchaseStatus.DRAFT);
                    case PAID -> registeredWith(PaymentStatus.PAID, root, criteriaBuilder);
                    case PENDING -> registeredWith(PaymentStatus.PENDING, root, criteriaBuilder);
                    case PARTIAL -> registeredWith(PaymentStatus.PARTIAL, root, criteriaBuilder);
                });
            }
            if (query.from() != null) {
                predicates.add(criteriaBuilder.greaterThanOrEqualTo(root.get("documentDate"), query.from()));
            }
            if (query.to() != null) {
                predicates.add(criteriaBuilder.lessThanOrEqualTo(root.get("documentDate"), query.to()));
            }
            String text = SearchText.toSearchKey(query.text());
            if (!text.isEmpty()) {
                predicates.add(criteriaBuilder.like(root.get("searchText"), "%" + escape(text) + "%", ESCAPE));
            }
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static Predicate registeredWith(PaymentStatus status, jakarta.persistence.criteria.Root<Purchase> root,
            jakarta.persistence.criteria.CriteriaBuilder criteriaBuilder) {
        return criteriaBuilder.and(criteriaBuilder.equal(root.get("status"), PurchaseStatus.REGISTERED),
            criteriaBuilder.equal(root.get("paymentStatus"), status));
    }

    static String escape(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
