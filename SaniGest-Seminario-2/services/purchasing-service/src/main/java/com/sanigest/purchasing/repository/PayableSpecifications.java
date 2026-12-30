package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.PayableQuery;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.PayableAging;
import com.sanigest.purchasing.enums.PaymentCondition;
import com.sanigest.purchasing.enums.PaymentStatus;
import com.sanigest.purchasing.enums.PurchaseStatus;
import com.sanigest.purchasing.utils.SearchText;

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
 * Accounts payable filters over the purchase records. Always by {@code companyId}, by the types the user can read and only those
 * registered on credit and opening balances. Overdue and aging are expressed as ranges of {@code due_date} relative to
 * {@code query.today()} (without date arithmetic in SQL, so they use the index). Same semantics as billing-service's
 * {@code ReceivableSpecifications}.
 */
public final class PayableSpecifications {

    private PayableSpecifications() {}

    /** The list's rows: scope plus status, aging and due date range. */
    public static Specification<Purchase> matching(PayableQuery query) {
        return (root, criteria, cb) -> {
            var predicates = scopePredicates(query, root, cb);
            Path<BigDecimal> balance = root.get("balance");
            Path<LocalDate> dueDate = root.get("dueDate");
            if (query.status() != null) {
                predicates.add(switch (query.status()) {
                    case PENDING -> cb.equal(root.get("paymentStatus"), PaymentStatus.PENDING);
                    case PARTIAL -> cb.equal(root.get("paymentStatus"), PaymentStatus.PARTIAL);
                    case PAID -> cb.equal(root.get("paymentStatus"), PaymentStatus.PAID);
                    case OVERDUE -> cb.and(cb.gt(balance, BigDecimal.ZERO), cb.lessThan(dueDate, query.today()));
                });
            } else if (!query.includePaid()) {
                predicates.add(cb.gt(balance, BigDecimal.ZERO));
            }
            if (query.aging() != null) {
                predicates.add(cb.gt(balance, BigDecimal.ZERO));
                predicates.add(inAging(query.aging(), dueDate, query.today(), cb));
            }
            if (query.from() != null) predicates.add(cb.greaterThanOrEqualTo(dueDate, query.from()));
            if (query.to() != null) predicates.add(cb.lessThanOrEqualTo(dueDate, query.to()));
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    /**
     * Scope of "Pagado en el período": company, visible types, registered on credit, type, supplier and search.
     * Status, aging and due date do not narrow it.
     */
    public static Specification<Purchase> scope(PayableQuery query) {
        return (root, criteria, cb) -> cb.and(scopePredicates(query, root, cb).toArray(Predicate[]::new));
    }

    /** {@code dueDate} in the bucket: days overdue = today − due date. */
    public static Predicate inAging(PayableAging aging, Path<LocalDate> dueDate, LocalDate today, CriteriaBuilder cb) {
        var bounds = new ArrayList<Predicate>();
        // More days overdue = older due date: maxDays gives the lower limit of the due date.
        if (aging.maxDays() != Integer.MAX_VALUE) {
            bounds.add(cb.greaterThanOrEqualTo(dueDate, today.minusDays(aging.maxDays())));
        }
        if (aging.minDays() != Integer.MIN_VALUE) {
            bounds.add(cb.lessThanOrEqualTo(dueDate, today.minusDays(aging.minDays())));
        }
        return cb.and(bounds.toArray(Predicate[]::new));
    }

    private static List<Predicate> scopePredicates(PayableQuery query, Root<Purchase> root, CriteriaBuilder cb) {
        var predicates = new ArrayList<Predicate>();
        predicates.add(cb.equal(root.get("companyId"), query.companyId()));
        predicates.add(root.get("status").in(PurchaseStatus.REGISTERED, PurchaseStatus.OPENING_BALANCE));
        predicates.add(cb.equal(root.get("paymentCondition"), PaymentCondition.CREDIT));
        predicates.add(root.get("type").in(query.visibleTypes()));
        if (query.type() != null) predicates.add(cb.equal(root.get("type"), query.type()));
        if (query.supplierId() != null) predicates.add(cb.equal(root.get("supplierId"), query.supplierId()));
        String text = SearchText.key(query.text());
        if (!text.isEmpty()) {
            predicates.add(cb.like(root.get("searchText"), "%" + PurchaseSpecifications.escape(text) + "%", '\\'));
        }
        return predicates;
    }
}
