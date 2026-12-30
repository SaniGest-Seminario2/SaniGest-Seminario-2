package com.sanigest.billing.repository;

import com.sanigest.billing.entity.CashCollection;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Every query takes {@code companyId}: authorizing does not replace the company filter. */
public interface CashCollectionRepository extends JpaRepository<CashCollection, UUID> {

    Optional<CashCollection> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    /** Collections of a shift, from most recent to oldest. */
    List<CashCollection> findByCompanyIdAndSessionIdOrderByCreatedAtDescNumberDesc(long companyId, UUID sessionId);
}
