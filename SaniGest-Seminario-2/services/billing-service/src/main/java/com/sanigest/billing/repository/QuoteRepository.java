package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.query.QuoteQuery;
import com.sanigest.billing.entity.Quote;
import com.sanigest.billing.enums.status.QuoteStatus;
import com.sanigest.billing.utils.specification.InvoiceSpecifications;
import com.sanigest.billing.utils.text.SearchText;

import jakarta.persistence.LockModeType;
import jakarta.persistence.criteria.Predicate;

import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Every query takes {@code companyId}: authorizing does not replace the company filter. */
public interface QuoteRepository extends JpaRepository<Quote, UUID>, JpaSpecificationExecutor<Quote> {

    Optional<Quote> findByCompanyIdAndId(long companyId, UUID id);

    Optional<Quote> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    /** {@code FOR UPDATE}: two simultaneous conversions are serialized and only the first one creates the invoice. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT q FROM Quote q WHERE q.companyId = :companyId AND q.id = :id")
    Optional<Quote> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);

    static Specification<Quote> matching(QuoteQuery query) {
        return (root, criteria, criteriaBuilder) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(criteriaBuilder.equal(root.get("companyId"), query.companyId()));
            if (query.status() != null) {
                predicates.add(criteriaBuilder.equal(root.get("status"),
                    query.status() == QuoteStatus.EXPIRED ? QuoteStatus.OPEN : query.status()));
            }
            if (query.status() == QuoteStatus.OPEN) {
                predicates.add(criteriaBuilder.greaterThanOrEqualTo(root.get("validUntil"), query.today()));
            } else if (query.status() == QuoteStatus.EXPIRED) {
                predicates.add(criteriaBuilder.lessThan(root.get("validUntil"), query.today()));
            }
            String text = SearchText.toSearchKey(query.text());
            if (!text.isEmpty()) {
                predicates.add(criteriaBuilder.like(root.get("searchText"),
                    "%" + InvoiceSpecifications.escape(text) + "%", '\\'));
            }
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }
}
