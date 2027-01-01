package com.sanigest.billing.utils.specification;

import com.sanigest.billing.dtos.query.InvoiceQuery;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.status.PaymentStatus;
import com.sanigest.billing.utils.text.SearchText;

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
        return (root, criteria, criteriaBuilder) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(criteriaBuilder.equal(root.get("companyId"), query.companyId()));
            predicates.add(criteriaBuilder.notEqual(root.get("status"), InvoiceStatus.OPENING_BALANCE));
            if (query.status() != null) {
                predicates.add(switch (query.status()) {
                    case DRAFT -> criteriaBuilder.equal(root.get("status"), InvoiceStatus.DRAFT);
                    case PAID -> issuedWith(PaymentStatus.PAID, root, criteriaBuilder);
                    case PENDING -> issuedWith(PaymentStatus.PENDING, root, criteriaBuilder);
                    case PARTIAL -> issuedWith(PaymentStatus.PARTIAL, root, criteriaBuilder);
                });
            }
            if (query.paymentCondition() != null) {
                predicates.add(criteriaBuilder.equal(root.get("paymentCondition"), query.paymentCondition()));
            }
            if (query.from() != null) {
                predicates.add(criteriaBuilder.greaterThanOrEqualTo(root.get("issueDate"), query.from()));
            }
            if (query.to() != null) {
                predicates.add(criteriaBuilder.lessThanOrEqualTo(root.get("issueDate"), query.to()));
            }
            String text = SearchText.toSearchKey(query.text());
            if (!text.isEmpty()) {
                predicates.add(criteriaBuilder.like(root.get("searchText"), "%" + escape(text) + "%", ESCAPE));
            }
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static Predicate issuedWith(PaymentStatus status, Root<Invoice> root, CriteriaBuilder criteriaBuilder) {
        return criteriaBuilder.and(criteriaBuilder.equal(root.get("status"), InvoiceStatus.ISSUED),
            criteriaBuilder.equal(root.get("paymentStatus"), status));
    }

    public static String escape(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
