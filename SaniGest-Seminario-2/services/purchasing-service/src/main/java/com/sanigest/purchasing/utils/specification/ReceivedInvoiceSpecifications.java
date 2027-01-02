package com.sanigest.purchasing.utils.specification;

import com.sanigest.purchasing.dtos.query.ReceivedInvoiceQuery;
import com.sanigest.purchasing.entity.ReceivedInvoice;
import com.sanigest.purchasing.utils.text.SearchText;

import jakarta.persistence.criteria.Predicate;

import java.util.ArrayList;

import org.springframework.data.jpa.domain.Specification;

/** Filters of the received invoices list: always by {@code companyId}. */
public final class ReceivedInvoiceSpecifications {

    private ReceivedInvoiceSpecifications() {}

    public static Specification<ReceivedInvoice> matching(ReceivedInvoiceQuery query) {
        return (root, criteria, criteriaBuilder) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(criteriaBuilder.equal(root.get("companyId"), query.companyId()));
            if (query.status() != null) predicates.add(criteriaBuilder.equal(root.get("status"), query.status()));
            String text = SearchText.toSearchKey(query.text());
            if (!text.isEmpty()) {
                predicates.add(criteriaBuilder.like(root.get("searchText"),
                    "%" + PurchaseSpecifications.escape(text) + "%", '\\'));
            }
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }
}
