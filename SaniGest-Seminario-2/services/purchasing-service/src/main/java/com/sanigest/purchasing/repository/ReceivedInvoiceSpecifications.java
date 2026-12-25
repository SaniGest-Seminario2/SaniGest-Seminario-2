package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.ReceivedInvoiceQuery;
import com.sanigest.purchasing.entity.ReceivedInvoice;
import com.sanigest.purchasing.utils.SearchText;

import jakarta.persistence.criteria.Predicate;

import java.util.ArrayList;

import org.springframework.data.jpa.domain.Specification;

/** Filtros del listado de facturas recibidas: siempre por {@code companyId}. */
public final class ReceivedInvoiceSpecifications {

    private ReceivedInvoiceSpecifications() {}

    public static Specification<ReceivedInvoice> matching(ReceivedInvoiceQuery query) {
        return (root, criteria, cb) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.equal(root.get("companyId"), query.companyId()));
            if (query.status() != null) predicates.add(cb.equal(root.get("status"), query.status()));
            String text = SearchText.key(query.text());
            if (!text.isEmpty()) {
                predicates.add(cb.like(root.get("searchText"), "%" + PurchaseSpecifications.escape(text) + "%", '\\'));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
