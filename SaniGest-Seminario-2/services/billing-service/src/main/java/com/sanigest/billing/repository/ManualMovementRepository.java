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

/** Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface ManualMovementRepository extends JpaRepository<ManualMovement, UUID> {

    Optional<ManualMovement> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    /** {@code FOR UPDATE}: anular y adjuntar se serializan. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM ManualMovement m WHERE m.companyId = :companyId AND m.id = :id")
    Optional<ManualMovement> findForUpdate(long companyId, UUID id);

    /** {@code FOR UPDATE}, siempre en el mismo orden. Los que no son manuales se ignoran. */
    @Query(nativeQuery = true, value = """
        SELECT CAST(id AS text) FROM manual_movements WHERE company_id = :companyId AND id IN (:ids) ORDER BY id FOR UPDATE""")
    List<String> lockAll(long companyId, Collection<UUID> ids);
}
