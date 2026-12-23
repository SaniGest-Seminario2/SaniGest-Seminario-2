package com.sanigest.billing.repository;

import com.sanigest.billing.entity.CashCollection;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface CashCollectionRepository extends JpaRepository<CashCollection, UUID> {

    Optional<CashCollection> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    /** Cobros de un turno, del más reciente al más antiguo. */
    List<CashCollection> findByCompanyIdAndSessionIdOrderByCreatedAtDescNumberDesc(long companyId, UUID sessionId);
}
