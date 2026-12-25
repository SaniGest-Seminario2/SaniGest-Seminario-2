package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.SaleQuery;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.utils.SearchText;

import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;

import java.time.LocalDate;
import java.util.ArrayList;

import org.springframework.data.jpa.domain.Specification;

/**
 * Filtros de ventas sobre las facturas: siempre por {@code companyId} y solo emitidas (nunca borradores). Usa el índice
 * parcial {@code ix_invoices_company_sales} (db/invoices.sql).
 */
public final class SaleSpecifications {

    private SaleSpecifications() {}

    public static Specification<Invoice> matching(SaleQuery query) {
        return (root, criteria, cb) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.equal(root.get("companyId"), query.companyId()));
            predicates.add(cb.equal(root.get("status"), InvoiceStatus.ISSUED));
            Path<LocalDate> issueDate = root.get("issueDate");
            if (query.from() != null) predicates.add(cb.greaterThanOrEqualTo(issueDate, query.from()));
            if (query.to() != null) predicates.add(cb.lessThanOrEqualTo(issueDate, query.to()));
            if (query.paymentCondition() != null) {
                predicates.add(cb.equal(root.get("paymentCondition"), query.paymentCondition()));
            }
            if (query.paymentStatus() != null) predicates.add(cb.equal(root.get("paymentStatus"), query.paymentStatus()));
            if (query.customerId() != null) predicates.add(cb.equal(root.get("customerId"), query.customerId()));
            String text = SearchText.key(query.text());
            if (!text.isEmpty()) {
                predicates.add(cb.like(root.get("searchText"), "%" + InvoiceSpecifications.escape(text) + "%", '\\'));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
