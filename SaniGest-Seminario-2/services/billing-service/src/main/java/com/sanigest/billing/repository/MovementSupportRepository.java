package com.sanigest.billing.repository;

import com.sanigest.billing.entity.MovementSupport;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Every query takes {@code companyId}: authorizing does not replace the company filter. */
public interface MovementSupportRepository extends JpaRepository<MovementSupport, UUID> {

    Optional<MovementSupport> findByCompanyIdAndMovementId(long companyId, UUID movementId);
}
