package com.sanigest.billing.repository;

import com.sanigest.billing.entity.MovementSupport;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface MovementSupportRepository extends JpaRepository<MovementSupport, UUID> {

    Optional<MovementSupport> findByCompanyIdAndMovementId(long companyId, UUID movementId);
}
