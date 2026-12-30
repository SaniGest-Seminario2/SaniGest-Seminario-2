package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.InvoiceQuery;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.PaymentStatus;
import com.sanigest.billing.utils.SearchText;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

import java.util.ArrayList;

import org.springframework.data.jpa.domain.Specification;

/**
 * List filters. Always by {@code companyId}: authorizing does not replace the company filter.
 * <p>
 * The text searches {@code search_text} (number, NCF and customer), ignoring accents and case. The user's {@code %}
 * and {@code _} wildcards are escaped: they search for the literal character.
 */
public final class InvoiceSpecifications {

    private static final char ESCAPE = '\\';

    private InvoiceSpecifications() {}

    public static Specification<Invoice> matching(InvoiceQuery query) {
        return (root, criteria, cb) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.equal(root.get("companyId"), query.companyId()));
            predicates.add(cb.notEqual(root.get("status"), InvoiceStatus.OPENING_BALANCE));
            if (query.status() != null) {
                predicates.add(switch (query.status()) {
                    case DRAFT -> cb.equal(root.get("status"), InvoiceStatus.DRAFT);
                    case PAID -> issuedWith(PaymentStatus.PAID, root, cb);
                    case PENDING -> issuedWith(PaymentStatus.PENDING, root, cb);
                    case PARTIAL -> issuedWith(PaymentStatus.PARTIAL, root, cb);
                });
            }
            if (query.paymentCondition() != null) {
                predicates.add(cb.equal(root.get("paymentCondition"), query.paymentCondition()));
            }
            if (query.from() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("issueDate"), query.from()));
            }
            if (query.to() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("issueDate"), query.to()));
            }
            String text = SearchText.key(query.text());
            if (!text.isEmpty()) {
                predicates.add(cb.like(root.get("searchText"), "%" + escape(text) + "%", ESCAPE));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static Predicate issuedWith(PaymentStatus status, Root<Invoice> root, CriteriaBuilder cb) {
        return cb.and(cb.equal(root.get("status"), InvoiceStatus.ISSUED),
            cb.equal(root.get("paymentStatus"), status));
    }

    public static String escape(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
