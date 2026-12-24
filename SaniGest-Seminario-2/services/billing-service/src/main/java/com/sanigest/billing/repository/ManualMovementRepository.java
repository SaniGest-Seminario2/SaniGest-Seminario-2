package com.sanigest.billing.repository;

import com.sanigest.billing.entity.ManualMovement;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface ManualMovementRepository extends JpaRepository<ManualMovement, UUID> {

    Optional<ManualMovement> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);
}
