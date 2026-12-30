package com.sanigest.billing.repository;

import com.sanigest.billing.entity.ManualMovement;

import jakarta.persistence.LockModeType;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Every query takes {@code companyId}: authorizing does not replace the company filter. */
public interface ManualMovementRepository extends JpaRepository<ManualMovement, UUID> {

    Optional<ManualMovement> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    /** {@code FOR UPDATE}: voiding and attaching are serialized. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM ManualMovement m WHERE m.companyId = :companyId AND m.id = :id")
    Optional<ManualMovement> findForUpdate(long companyId, UUID id);

    /** {@code FOR UPDATE}, always in the same order. The ones that are not manual are ignored. */
    @Query(nativeQuery = true, value = """
        SELECT CAST(id AS text) FROM manual_movements WHERE company_id = :companyId AND id IN (:ids) ORDER BY id FOR UPDATE""")
    List<String> lockAll(long companyId, Collection<UUID> ids);
}
