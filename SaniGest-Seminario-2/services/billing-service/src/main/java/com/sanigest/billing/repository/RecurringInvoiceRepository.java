package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.query.RecurringInvoiceQuery;
import com.sanigest.billing.entity.RecurringInvoice;
import com.sanigest.billing.utils.specification.InvoiceSpecifications;
import com.sanigest.billing.utils.text.SearchText;

import jakarta.persistence.LockModeType;
import jakarta.persistence.criteria.Predicate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** User queries take {@code companyId}; those of the automatic task go through every company. */
public interface RecurringInvoiceRepository extends JpaRepository<RecurringInvoice, UUID>,
        JpaSpecificationExecutor<RecurringInvoice> {

    Optional<RecurringInvoice> findByCompanyIdAndId(long companyId, UUID id);

    Optional<RecurringInvoice> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM RecurringInvoice r WHERE r.companyId = :companyId AND r.id = :id")
    Optional<RecurringInvoice> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);

    /** {@code FOR UPDATE}: two instances of the service do not create two drafts for the same date. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM RecurringInvoice r WHERE r.id = :id")
    Optional<RecurringInvoice> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
        SELECT r.id FROM RecurringInvoice r
        WHERE r.status = com.sanigest.billing.enums.status.RecurringInvoiceStatus.ACTIVE AND r.nextDate <= :today
        ORDER BY r.nextDate, r.id""")
    List<UUID> findDueIds(@Param("today") LocalDate today, Limit limit);

    static Specification<RecurringInvoice> matching(RecurringInvoiceQuery query) {
        return (root, criteria, criteriaBuilder) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(criteriaBuilder.equal(root.get("companyId"), query.companyId()));
            if (query.status() != null) predicates.add(criteriaBuilder.equal(root.get("status"), query.status()));
            String text = SearchText.toSearchKey(query.text());
            if (!text.isEmpty()) {
                predicates.add(criteriaBuilder.like(root.get("searchText"),
                    "%" + InvoiceSpecifications.escape(text) + "%", '\\'));
            }
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }
}
