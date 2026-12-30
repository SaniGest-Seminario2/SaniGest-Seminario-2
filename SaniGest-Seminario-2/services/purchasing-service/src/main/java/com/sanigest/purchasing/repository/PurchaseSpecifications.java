package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.PurchaseQuery;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.PaymentStatus;
import com.sanigest.purchasing.enums.PurchaseStatus;
import com.sanigest.purchasing.utils.SearchText;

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
        return (root, criteria, cb) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.equal(root.get("companyId"), query.companyId()));
            predicates.add(cb.notEqual(root.get("status"), PurchaseStatus.OPENING_BALANCE));
            predicates.add(root.get("type").in(query.visibleTypes()));
            if (query.type() != null) {
                predicates.add(cb.equal(root.get("type"), query.type()));
            }
            if (query.status() != null) {
                predicates.add(switch (query.status()) {
                    case DRAFT -> cb.equal(root.get("status"), PurchaseStatus.DRAFT);
                    case PAID -> registeredWith(PaymentStatus.PAID, root, cb);
                    case PENDING -> registeredWith(PaymentStatus.PENDING, root, cb);
                    case PARTIAL -> registeredWith(PaymentStatus.PARTIAL, root, cb);
                });
            }
            if (query.from() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("documentDate"), query.from()));
            }
            if (query.to() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("documentDate"), query.to()));
            }
            String text = SearchText.key(query.text());
            if (!text.isEmpty()) {
                predicates.add(cb.like(root.get("searchText"), "%" + escape(text) + "%", ESCAPE));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static Predicate registeredWith(PaymentStatus status, jakarta.persistence.criteria.Root<Purchase> root,
            jakarta.persistence.criteria.CriteriaBuilder cb) {
        return cb.and(cb.equal(root.get("status"), PurchaseStatus.REGISTERED),
            cb.equal(root.get("paymentStatus"), status));
    }

    static String escape(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
