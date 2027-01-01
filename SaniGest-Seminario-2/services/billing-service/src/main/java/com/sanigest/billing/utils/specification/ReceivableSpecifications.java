package com.sanigest.billing.utils.specification;

import com.sanigest.billing.dtos.query.ReceivableQuery;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.filter.ReceivableAging;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.status.PaymentStatus;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.utils.text.SearchText;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.springframework.data.jpa.domain.Specification;

/**
 * Accounts receivable filters on invoices. Always by {@code companyId}, and only those issued on credit and opening
 * balances. Overdue and
 * aging are expressed as ranges of {@code due_date} relative to {@code query.today()} (no date arithmetic in SQL, so
 * they use the index).
 */
public final class ReceivableSpecifications {

    private ReceivableSpecifications() {}

    /** The list's rows: scope plus status, aging and due date range. */
    public static Specification<Invoice> matching(ReceivableQuery query) {
        return (root, criteria, criteriaBuilder) -> {
            var predicates = scopePredicates(query, root, criteriaBuilder);
            Path<BigDecimal> balance = root.get("balance");
            Path<LocalDate> dueDate = root.get("dueDate");
            if (query.status() != null) {
                predicates.add(switch (query.status()) {
                    case PENDING -> criteriaBuilder.equal(root.get("paymentStatus"), PaymentStatus.PENDING);
                    case PARTIAL -> criteriaBuilder.equal(root.get("paymentStatus"), PaymentStatus.PARTIAL);
                    case PAID -> criteriaBuilder.equal(root.get("paymentStatus"), PaymentStatus.PAID);
                    case OVERDUE -> criteriaBuilder.and(criteriaBuilder.gt(balance, BigDecimal.ZERO),
                        criteriaBuilder.lessThan(dueDate, query.today()));
                });
            } else if (!query.includePaid()) {
                predicates.add(criteriaBuilder.gt(balance, BigDecimal.ZERO));
            }
            if (query.aging() != null) {
                predicates.add(criteriaBuilder.gt(balance, BigDecimal.ZERO));
                predicates.add(inAging(query.aging(), dueDate, query.today(), criteriaBuilder));
            }
            if (query.from() != null) predicates.add(criteriaBuilder.greaterThanOrEqualTo(dueDate, query.from()));
            if (query.to() != null) predicates.add(criteriaBuilder.lessThanOrEqualTo(dueDate, query.to()));
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }

    /**
     * Scope of "Cobrado en el período": company, issued on credit, customer and search. Status, aging and due
     * date do not narrow it.
     */
    public static Specification<Invoice> matchingScope(ReceivableQuery query) {
        return (root, criteria, criteriaBuilder) -> criteriaBuilder.and(scopePredicates(query, root, criteriaBuilder)
            .toArray(Predicate[]::new));
    }

    /** {@code dueDate} in the bucket: days overdue = today − due date. */
    public static Predicate inAging(ReceivableAging aging, Path<LocalDate> dueDate, LocalDate today,
            CriteriaBuilder criteriaBuilder) {
        var bounds = new ArrayList<Predicate>();
        // More days overdue = older due date: maxDays gives the lower limit of the due date.
        if (aging.maxDays() != Integer.MAX_VALUE) {
            bounds.add(criteriaBuilder.greaterThanOrEqualTo(dueDate, today.minusDays(aging.maxDays())));
        }
        if (aging.minDays() != Integer.MIN_VALUE) {
            bounds.add(criteriaBuilder.lessThanOrEqualTo(dueDate, today.minusDays(aging.minDays())));
        }
        return criteriaBuilder.and(bounds.toArray(Predicate[]::new));
    }

    private static List<Predicate> scopePredicates(ReceivableQuery query, Root<Invoice> root,
        CriteriaBuilder criteriaBuilder) {
        var predicates = new ArrayList<Predicate>();
        predicates.add(criteriaBuilder.equal(root.get("companyId"), query.companyId()));
        predicates.add(root.get("status").in(InvoiceStatus.ISSUED, InvoiceStatus.OPENING_BALANCE));
        predicates.add(criteriaBuilder.equal(root.get("paymentCondition"), PaymentCondition.CREDIT));
        if (query.customerId() != null) predicates.add(criteriaBuilder.equal(root.get("customerId"),
            query.customerId()));
        String text = SearchText.toSearchKey(query.text());
        if (!text.isEmpty()) {
            predicates.add(criteriaBuilder.like(root.get("searchText"), "%" + InvoiceSpecifications.escape(text) + "%",
                '\\'));
        }
        return predicates;
    }
}
