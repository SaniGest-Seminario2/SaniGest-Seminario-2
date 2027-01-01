package com.sanigest.billing.utils.specification;

import com.sanigest.billing.dtos.query.SaleQuery;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.utils.text.SearchText;

import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;

import java.time.LocalDate;
import java.util.ArrayList;

import org.springframework.data.jpa.domain.Specification;

/**
 * Sales filters on invoices: always by {@code companyId} and only issued ones (never drafts). It uses the partial index
 * {@code ix_invoices_company_sales}.
 */
public final class SaleSpecifications {

    private SaleSpecifications() {}

    public static Specification<Invoice> matching(SaleQuery query) {
        return (root, criteria, criteriaBuilder) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(criteriaBuilder.equal(root.get("companyId"), query.companyId()));
            predicates.add(criteriaBuilder.equal(root.get("status"), InvoiceStatus.ISSUED));
            Path<LocalDate> issueDate = root.get("issueDate");
            if (query.from() != null) predicates.add(criteriaBuilder.greaterThanOrEqualTo(issueDate, query.from()));
            if (query.to() != null) predicates.add(criteriaBuilder.lessThanOrEqualTo(issueDate, query.to()));
            if (query.paymentCondition() != null) {
                predicates.add(criteriaBuilder.equal(root.get("paymentCondition"), query.paymentCondition()));
            }
            if (query.paymentStatus() != null) predicates.add(criteriaBuilder.equal(root.get("paymentStatus"),
                query.paymentStatus()));
            if (query.customerId() != null) predicates.add(criteriaBuilder.equal(root.get("customerId"),
                query.customerId()));
            String text = SearchText.toSearchKey(query.text());
            if (!text.isEmpty()) {
                predicates.add(criteriaBuilder.like(root.get("searchText"),
                    "%" + InvoiceSpecifications.escape(text) + "%", '\\'));
            }
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }
}
